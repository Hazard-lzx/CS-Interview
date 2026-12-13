"""面试官图组装 + Redis Checkpointer 生命周期

与状态图的对应：
- 10 个逻辑节点全部实现；「提问→等回答」拆为 ask+wait 两类物理节点
  （interrupt 恢复时只有无 LLM 的 wait 节点重跑，见 nodes.py 模块注释）
- next_route 逻辑节点 → 纯代码条件边 route_to_next
- Checkpointer：AsyncRedisSaver + TTL 30 天（default_ttl 分钟单位，refresh_on_read
  读时续期）——活跃会话滑动保鲜，面试结束后 30 天自动清理，无需手动过期
"""
import asyncio
import logging

from langgraph.checkpoint.base import BaseCheckpointSaver
from langgraph.checkpoint.redis import AsyncRedisSaver
from langgraph.graph import END, START, StateGraph

from app.config import settings
from app.interview import nodes
from app.interview.state import InterviewState

logger = logging.getLogger("ai-service.interview.graph")


def build_graph(checkpointer: BaseCheckpointSaver):
    """组装面试状态图（checkpointer 由调用方注入：生产 Redis / 测试 InMemory）"""
    b = StateGraph(InterviewState)

    b.add_node("open", nodes.open_node)
    b.add_node("self_intro_ask", nodes.self_intro_ask)
    b.add_node("wait_user", nodes.wait_user)
    b.add_node("duplicate_message", nodes.duplicate_message)
    b.add_node("critique_self_intro", nodes.critique_self_intro)
    b.add_node("bagu_ask", nodes.bagu_ask)
    b.add_node("critique_answer", nodes.critique_answer)
    b.add_node("followup_ask", nodes.followup_ask)
    b.add_node("coding_ask", nodes.coding_ask)
    b.add_node("wait_code", nodes.wait_code)
    b.add_node("critique_code", nodes.critique_code)
    b.add_node("closing_invite", nodes.closing_invite)
    b.add_node("wait_closing", nodes.wait_closing)
    b.add_node("closing_answer", nodes.closing_answer)
    b.add_node("finalize", nodes.finalize)

    b.add_edge(START, "open")
    b.add_edge("open", "self_intro_ask")
    b.add_edge("self_intro_ask", "wait_user")

    # 用户发言后：强制结束 → 收尾；自我介绍 → 暖场评分；八股/追问回答 → 评分
    b.add_conditional_edges(
        "wait_user", nodes.route_after_wait,
        ["duplicate_message", "critique_self_intro", "critique_answer", "closing_answer"],
    )
    b.add_edge("duplicate_message", "wait_user")
    # 自我介绍评分（不计分）后即进入正题
    b.add_conditional_edges(
        "critique_self_intro", nodes.route_to_next,
        ["bagu_ask", "coding_ask", "closing_invite"],
    )
    # 评分后：低分且可追问 → 追问；否则 next_route（还有题/算法题/收尾）
    b.add_conditional_edges(
        "critique_answer", nodes.route_after_critique,
        ["followup_ask", "bagu_ask", "coding_ask", "closing_invite"],
    )
    b.add_edge("followup_ask", "wait_user")
    b.add_edge("bagu_ask", "wait_user")  # 提问后等待候选人回答

    b.add_edge("coding_ask", "wait_code")
    b.add_conditional_edges(
        "wait_code", nodes.route_after_code,
        ["critique_code", "bagu_ask", "coding_ask", "closing_invite", "closing_answer"],
    )
    b.add_conditional_edges(
        "critique_code", nodes.route_to_next,
        ["bagu_ask", "coding_ask", "closing_invite"],
    )

    b.add_edge("closing_invite", "wait_closing")
    b.add_edge("wait_closing", "closing_answer")
    b.add_edge("closing_answer", "finalize")
    b.add_edge("finalize", END)

    return b.compile(checkpointer=checkpointer)


# ---------------- 生产 Checkpointer 生命周期（进程级单例） ----------------

_graph = None
_saver: AsyncRedisSaver | None = None
_init_lock = asyncio.Lock()


async def _close_saver(saver: AsyncRedisSaver | None) -> None:
    """关闭 saver 自有的 Redis client；外部注入 client 由调用方负责。"""
    if saver is None or not getattr(saver, "_owns_its_client", True):
        return
    client = getattr(saver, "_redis", None)
    if client is not None:
        try:
            await client.aclose()
        except Exception:  # noqa: BLE001
            logger.warning("redis client close failed", exc_info=True)


async def init_graph() -> bool:
    """建连 Redis 并建索引（asetup 幂等）；失败不阻塞服务。

    启动失败后，get_graph() 会在后续面试请求中再次尝试；初始化锁避免并发建连。
    """
    global _graph, _saver
    if _graph is not None:
        return True
    async with _init_lock:
        if _graph is not None:
            return True
        candidate: AsyncRedisSaver | None = None
        try:
            ttl_minutes = settings.interview_checkpoint_ttl_days * 24 * 60
            candidate = AsyncRedisSaver(
                redis_url=settings.redis_url,
                # TTL 机制说明：default_ttl 对所有 checkpoint key 设过期（分钟），
                # refresh_on_read 读时续期 —— 活跃面试滑动保鲜，结束/中断后 30 天自动清理
                ttl={"default_ttl": ttl_minutes, "refresh_on_read": True},
            )
            await candidate.asetup()  # 建 RediSearch 索引（幂等）
            graph = build_graph(candidate)
            _saver, _graph = candidate, graph
            logger.info(
                "interview graph initialized, redis=%s ttl_days=%s",
                settings.redis_url.split("@")[-1], settings.interview_checkpoint_ttl_days,
            )
            return True
        except Exception:  # noqa: BLE001
            await _close_saver(candidate)
            _saver = None
            _graph = None
            logger.warning(
                "interview graph init failed (redis unreachable?), will retry on next request",
                exc_info=True,
            )
            return False


async def close_graph() -> None:
    """关闭 Redis 连接（0.5.2 版 saver 无公开 aclose，走 `_redis`；失败仅告警）。"""
    global _graph, _saver
    async with _init_lock:
        saver, _saver = _saver, None
        _graph = None
        await _close_saver(saver)


async def get_graph():
    """取进程级图实例；未初始化时惰性重试，仍失败则抛 RuntimeError → api 层转 503。"""
    if _graph is None:
        await init_graph()
    if _graph is None:
        raise RuntimeError("interview graph not initialized (redis unavailable?)")
    return _graph
