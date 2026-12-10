"""Demo 运行时引擎：内存图 + SSE 桥接 + 报告生成

与生产链路的差别只有三处，面试逻辑本身完全共用 app/interview 下的状态图：
- Checkpointer 用 InMemorySaver（进程内存），生产用 Redis（断点可跨进程恢复）
- 不回调任何 Java 服务：不走 /internal/keys/resolve，Key 由请求头带进来
- 不统计 token 用量：跳过 /internal/keys/usage-record

SSE 事件名与生产一致，前端按同一套协议消费：
  token / message_done / stage / interrupt / final / ping / error
"""
import asyncio
import logging

from langchain_core.messages import HumanMessage, SystemMessage
from langgraph.checkpoint.memory import InMemorySaver

from app.interview import context, prompts
from app.interview.api import _pending_interrupt, _summary, _waiting_for
from app.interview.graph import build_graph
from app.llm import get_chat_model, usage_of
from app.report_generate import (
    REPORT_MAX_TOKENS,
    ReportGenerateError,
    build_scores_detail,
    build_transcript_digest,
    parse_report,
)

logger = logging.getLogger("ai-service.demo.engine")

_GRAPH = None
_LOCKS: dict[str, asyncio.Lock] = {}


def init() -> None:
    """进程级单例图（内存 checkpointer）。启动时调用一次，失败也不影响其他接口。"""
    global _GRAPH
    if _GRAPH is not None:
        return
    _GRAPH = build_graph(InMemorySaver())
    logger.info("demo interview graph ready (in-memory checkpointer)")


def get_graph():
    if _GRAPH is None:
        raise RuntimeError("面试图未初始化")
    return _GRAPH


def config_of(thread_id: str) -> dict:
    return {"configurable": {"thread_id": thread_id}}


def lock_of(thread_id: str) -> asyncio.Lock:
    """同一场面试串行执行：前端连点两次也不会让两个图执行交错"""
    return _LOCKS.setdefault(thread_id, asyncio.Lock())


async def snapshot_of(thread_id: str):
    return await get_graph().aget_state(config_of(thread_id))


def status_of(snapshot) -> dict:
    """阶段摘要 + 在等什么输入（前端据此切换输入区）"""
    data = _summary(snapshot.values)
    data["waitingFor"] = _waiting_for(snapshot)
    intr = _pending_interrupt(snapshot)
    if intr is not None:
        data["interrupt"] = intr
    return data


async def run_stream(thread_id: str, graph_input, byok: dict, *, ping_seconds: float = 15.0):
    """驱动图执行并桥接成 SSE 事件流。

    产出 (event, payload)；流末尾额外产出 ("__assistant", {...}) 供调用方落库，
    这个事件不会发给浏览器。

    graph_input 语义与生产一致：
      - dict：全新会话的初始状态
      - None：从 checkpoint 续跑被中断的节点
      - Command(resume=...)：从 interrupt 恢复（发言 / 判题回填 / 结束）
    """
    graph = get_graph()
    queue: asyncio.Queue = asyncio.Queue()
    usage = {"in": 0, "out": 0}
    parts: list[str] = []

    async def consume() -> None:
        try:
            async for ev in graph.astream_events(graph_input, config_of(thread_id), version="v2"):
                kind = ev.get("event")
                tags = ev.get("tags") or []
                if kind == "on_chat_model_stream":
                    # 双 Agent 隔离：只外发提问官的 token，评分官静默
                    if context.TAG_INTERVIEWER not in tags:
                        continue
                    chunk = (ev.get("data") or {}).get("chunk")
                    content = getattr(chunk, "content", None)
                    if isinstance(content, str) and content:
                        parts.append(content)
                        await queue.put(("token", {"content": content}))
                elif kind == "on_chat_model_end":
                    out = (ev.get("data") or {}).get("output")
                    token_in, token_out = usage_of(out)
                    usage["in"] += token_in
                    usage["out"] += token_out
                    if context.TAG_INTERVIEWER in tags:
                        await queue.put(("message_done", {"tokenIn": token_in, "tokenOut": token_out}))
                elif kind == "on_custom_event":
                    await queue.put((ev.get("name"), ev.get("data")))
        except Exception as e:  # noqa: BLE001 - 失败以 error 事件收尾，图停在当前 checkpoint 可重试
            logger.warning("demo stream failed thread=%s: %s %s",
                           thread_id, type(e).__name__, str(e)[:200])
            await queue.put(("error", {"code": 50100,
                                       "message": f"LLM 调用失败，请检查 Key 与模型配置（{type(e).__name__}）"}))
        finally:
            await queue.put(None)

    # contextvar 必须在本任务创建前写入，子任务才会继承到 BYOK 四要素
    context.set_byok_key(byok)
    task = asyncio.create_task(consume())
    try:
        while True:
            try:
                item = await asyncio.wait_for(queue.get(), timeout=ping_seconds)
            except asyncio.TimeoutError:
                yield "ping", {}
                continue
            if item is None:
                break
            name, data = item
            if name:
                yield name, data
    finally:
        if not task.done():
            task.cancel()  # 浏览器断开：中止本次执行，checkpoint 保留

    text = "".join(parts)
    stage = None
    try:
        snapshot = await snapshot_of(thread_id)
        stage = snapshot.values.get("stage")
        if not text:
            # 续跑/回放场景没有新 token，取 checkpoint 里最后一条面试官发言
            for m in reversed(snapshot.values.get("messages") or []):
                if getattr(m, "type", "") == "ai":
                    text = getattr(m, "content", "") or ""
                    break
    except Exception:  # noqa: BLE001 - 摘要失败不影响已输出的对话
        logger.warning("snapshot after stream failed thread=%s", thread_id, exc_info=True)

    yield "__assistant", {"text": text, "stage": stage, "tokenIn": usage["in"], "tokenOut": usage["out"]}


async def generate_report(thread_id: str, byok: dict) -> dict:
    """从 checkpointer 读完整面试状态 → 生成结构化评估报告。

    与生产 report_generate.generate_report 同一条 Prompt 链路，差别只在 Key 来源
    （这里用请求头带来的 BYOK，不查 user 服务）。
    """
    snapshot = await snapshot_of(thread_id)
    values = snapshot.values or {}
    if not values:
        raise ReportGenerateError("面试记录不存在")

    user_prompt = prompts.render_report(
        position_type=values.get("position_type") or "backend",
        difficulty=int(values.get("difficulty") or 2),
        scores_detail=build_scores_detail(values.get("scores") or []),
        transcript_digest=build_transcript_digest(values.get("messages") or []),
    )
    model = get_chat_model(byok, temperature=0.2, max_tokens=REPORT_MAX_TOKENS)
    try:
        resp = await model.ainvoke([
            SystemMessage(content=prompts.P5_REPORT_SYSTEM),
            HumanMessage(content=user_prompt),
        ])
    except Exception as e:  # noqa: BLE001 - 失败原因透传给前端
        logger.warning("demo report llm failed thread=%s: %s", thread_id, type(e).__name__)
        raise ReportGenerateError(f"LLM 调用失败: {type(e).__name__}") from e

    return parse_report(getattr(resp, "content", "") or "")
