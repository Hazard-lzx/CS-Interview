"""面试编排 API

接口（全部 X-Internal-Token 鉴权；SSE 事件协议）：
- POST /ai/interview/start                  启动/恢复一场面试（SSE 流式开场白）
- POST /ai/interview/{threadId}/message     用户发言（SSE 流式回复）
- POST /ai/interview/{threadId}/code-result 回填判题结果（SSE 流式点评）
- POST /ai/interview/{threadId}/end         主动结束（SSE 流式收尾）
- GET  /ai/interview/{threadId}/state       查询当前阶段（断线恢复用，非 SSE）

BYOK：四要素走 X-AI-* Header（同 /ai/chat/stream），经 contextvar 注入节点，
绝不写入 state/checkpoint。X-AI-Key-Id + X-User-Id 存在时回传 token 用量。

curl 冒烟（dev）：
  curl -N -X POST localhost:8000/ai/interview/start \\
    -H "X-Internal-Token: dev-internal-token-change-me" \\
    -H "X-AI-Provider: deepseek" -H "X-AI-Key: sk-..." \\
    -H "X-AI-Model: deepseek-v4-flash" -H "X-AI-Base-Url: https://api.deepseek.com" \\
    -H "X-AI-Key-Id: 1" -H "X-User-Id: 1" -H "Content-Type: application/json" \\
    -d '{"sessionId":1,"userId":1,"positionType":"backend","interviewType":"technical",
         "difficulty":2,"questionCount":2,
         "config":{"codingEnabled":true,"followupMax":2},
         "preselectedQuestions":[
           {"questionId":31,"title":"讲讲 MySQL 索引","kpId":21,"keyPoints":"B+树;聚簇/二级;回表"},
           {"questionId":101,"title":"两数之和","type":3,"kpId":5}]}'
  # 后续轮次: POST /ai/interview/interview-1/message  -d '{"content":"..."}'
  # 判题回填: POST /ai/interview/interview-1/code-result -d '{"action":"submit","judgeResult":{...}}'
  # 主动结束: POST /ai/interview/interview-1/end
"""
import asyncio
import logging
import weakref
from contextlib import nullcontext

from fastapi import APIRouter, Depends, Header, HTTPException
from fastapi.responses import StreamingResponse
from langgraph.types import Command

from app.config import settings
from app.common import ok, require_internal_token, sse_event
from app.interview import context
from app.interview.graph import get_graph
from app.internal import report_usage
from app.llm import usage_of
from app.schemas import CodeResultRequest, MessageRequest, StartRequest
from app.schemas.common import ByokKey

logger = logging.getLogger("ai-service.interview.api")

router = APIRouter(prefix="/ai/interview", dependencies=[Depends(require_internal_token)])


class InterviewStartValidationError(ValueError):
    """面试启动载荷与当前图能力不匹配。"""


_thread_locks: weakref.WeakValueDictionary[str, asyncio.Lock] = weakref.WeakValueDictionary()


# ---------------- 辅助 ----------------

def _thread_lock(thread_id: str) -> asyncio.Lock:
    """同一 thread 的图驱动在进程内串行；锁对象无活跃引用时可回收。"""
    lock = _thread_locks.get(thread_id)
    if lock is None:
        lock = asyncio.Lock()
        _thread_locks[thread_id] = lock
    return lock


def _ensure_owner(snapshot, user_id: int) -> None:
    owner = str(snapshot.values.get("user_id") or "")
    if owner != str(user_id):
        raise HTTPException(status_code=403, detail="无权访问该面试会话")

def _byok(
    x_ai_provider: str,
    x_ai_key: str,
    x_ai_model: str,
    x_ai_base_url: str,
    x_ai_key_id: int | None,
) -> ByokKey:
    """BYOK 四要素 Header → key dict（get_chat_model 入参格式）"""
    return {
        "keyId": x_ai_key_id,
        "provider": x_ai_provider,
        "apiKey": x_ai_key,
        "baseUrl": x_ai_base_url,
        "modelName": x_ai_model,
    }


def _config(thread_id: str) -> dict:
    return {"configurable": {"thread_id": thread_id}}


def _summary(values: dict) -> dict:
    """checkpoint 摘要（断线恢复用，非全量 state）"""
    return {
        "stage": values.get("stage"),
        "questionIndex": int(values.get("question_index") or 0),
        "totalQuestions": int(values.get("question_count") or 0),
        "followupDepth": int(values.get("followup_depth") or 0),
        "finished": bool(values.get("finished")),
        "answeredCount": len(values.get("scores") or []),
        "processedMessageIds": list(values.get("processed_message_ids") or []),
    }


def _waiting_for(snapshot) -> str:
    """图当前等待什么输入（前端据此恢复交互界面）"""
    nxt = set(snapshot.next or [])
    if "wait_code" in nxt:
        return "code"
    if "wait_closing" in nxt:
        return "closing_question"
    if "wait_user" in nxt:
        return "message"
    return "none"


def _pending_interrupt(snapshot):
    """取出 interrupt 暂停态的载荷（wait_code 的题目约束，断线重连恢复 Monaco 用）"""
    for task in snapshot.tasks or []:
        for intr in getattr(task, "interrupts", None) or []:
            value = getattr(intr, "value", None)
            if value is not None:
                return value
    return None


def _snapshot_stream(snapshot, *, duplicate: bool = False) -> StreamingResponse:
    """回放当前 checkpoint 摘要；duplicate=True 表示重复 requestId 的幂等响应。"""
    async def replay():
        data = _summary(snapshot.values)
        data["waitingFor"] = _waiting_for(snapshot)
        if duplicate:
            data["duplicate"] = True
        yield sse_event("stage", data)
        if data["waitingFor"] == "code":
            intr = _pending_interrupt(snapshot)
            if intr:
                yield sse_event("interrupt", intr)
        yield sse_event("message_done", {"tokenIn": 0, "tokenOut": 0})

    return StreamingResponse(replay(), media_type="text/event-stream")


def _is_coding_question(question: dict) -> bool:
    value = question.get("type")
    return value == 3 or (
        isinstance(value, str) and value.strip().lower() in {"3", "coding"}
    )


def _build_initial_state(req: StartRequest, thread_id: str) -> dict:
    """构造图初始状态：拆分算法题 + 项目面虚拟队列。

    出题权在 Java 侧：coding 题（type=3）从队列中拆出单独走 interrupt 环节；
    项目深挖面（唯一 AI 出题场景）把简历项目亮点展开为虚拟题队列，P11 逐个生成。
    """
    coding_enabled = req.config.coding_enabled
    queue: list[dict] = []
    coding_q: dict | None = None
    questions = [
        q.model_dump(by_alias=True, exclude_none=True)
        for q in req.preselected_questions
    ]

    if req.interview_type == "project":
        highlights = []
        for p in (req.resume_context or {}).get("projects") or []:
            for h in p.get("highlights") or []:
                highlights.append({
                    "questionId": None, "title": h, "type": "project", "projectName": p.get("name"),
                })
        if not highlights:
            raise InterviewStartValidationError(
                "简历未解析出项目亮点，无法进行项目面"
            )
        queue = highlights
        coding_q = None  # 项目面不含手撕环节
        coding_enabled = False
    else:
        coding_indexes = [
            index for index, question in enumerate(questions)
            if _is_coding_question(question)
        ]
        if coding_indexes and not coding_enabled:
            raise InterviewStartValidationError(
                "载荷包含编程题，但 codingEnabled=false"
            )
        if len(coding_indexes) > 1:
            raise InterviewStartValidationError(
                "当前面试编排最多支持一道编程题"
            )
        if coding_indexes and coding_indexes[0] != len(questions) - 1:
            raise InterviewStartValidationError(
                "当前面试编排要求编程题位于 preselectedQuestions 末尾"
            )
        for question in questions:
            if _is_coding_question(question):
                coding_q = question
            else:
                queue.append(question)

    question_count = req.question_count or (len(queue) + (1 if coding_q else 0))
    return {
        "messages": [],
        "resume_context": req.resume_context,
        "session_id": str(req.session_id),
        "user_id": str(req.user_id),
        "thread_id": thread_id,
        "position_type": req.position_type,
        "interview_type": req.interview_type,
        "difficulty": req.difficulty,
        "question_queue": queue,
        "current_question": None,
        "question_index": 0,
        "question_count": question_count,
        "followup_depth": 0,
        "followup_max": req.config.followup_max,
        "coding_enabled": coding_enabled,
        "covered_highlights": [],
        "critique": None,
        "scores": [],
        "coding_question": coding_q,
        "judge_result": None,
        "stage": "init",
        "finished": False,
        "end_requested": False,
        "coding_done": False,
        "closing_question": None,
        "dig_point": None,
    }


async def _sse_from_graph(graph, config: dict, graph_input, *, byok: dict,
                          user_id: int | None, key_id: int | None,
                          lock: asyncio.Lock | None = None) -> StreamingResponse:
    """astream_events → SSE 桥接。

    - token 只透传 interviewer 标签（评分官静默，双 Agent 隔离）
    - on_custom_event 直通（stage / interrupt / final）
    - 图内 LLM 失败 → error 事件 {code:50100}，checkpoint 停在节点前可重试
    - 15s 无事件发 ping 心跳；结束后回传 token 用量（有 Key-Id 时）
    """
    queue: asyncio.Queue = asyncio.Queue(maxsize=settings.sse_queue_maxsize)
    usage = {"in": 0, "out": 0}

    async def consume() -> None:
        try:
            async for ev in graph.astream_events(graph_input, config, version="v2"):
                kind = ev.get("event")
                tags = ev.get("tags") or []
                if kind == "on_chat_model_stream":
                    if context.TAG_INTERVIEWER not in tags:
                        continue
                    chunk = (ev.get("data") or {}).get("chunk")
                    content = getattr(chunk, "content", None)
                    if isinstance(content, str) and content:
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
        except Exception as e:  # noqa: BLE001 - LLM 失败以 SSE error 收尾（50100）
            logger.warning("interview stream failed: %s %s", type(e).__name__, str(e)[:200])
            await queue.put(("error", {"code": 50100, "message": f"LLM 调用失败, 请检查Key ({type(e).__name__})"}))
        finally:
            current = asyncio.current_task()
            if current is None or not current.cancelling():
                await queue.put(None)

    async def gen():
        # BYOK 注入必须在消费任务创建前（contextvar 随任务继承传播进图节点）
        context.set_byok_key(byok)
        lock_context = lock if lock is not None else nullcontext()
        async with lock_context:
            task = asyncio.create_task(consume())
            try:
                while True:
                    try:
                        item = await asyncio.wait_for(queue.get(), timeout=settings.sse_ping_seconds)
                    except asyncio.TimeoutError:
                        yield sse_event("ping", {})
                        continue
                    if item is None:
                        break
                    name, data = item
                    if name:
                        yield sse_event(name, data)
            finally:
                if not task.done():
                    task.cancel()  # 客户端断开：中止本次图执行（checkpoint 保留，可重试）
        if key_id is not None and (usage["in"] or usage["out"]):
            await report_usage(user_id, key_id, usage["in"], usage["out"])

    return StreamingResponse(gen(), media_type="text/event-stream")


async def _snapshot_or_404(thread_id: str, user_id: int):
    graph = await get_graph()
    snapshot = await graph.aget_state(_config(thread_id))
    if not snapshot.values:
        raise HTTPException(status_code=404, detail="面试会话不存在")
    _ensure_owner(snapshot, user_id)
    return graph, snapshot


async def _require_graph():
    try:
        return await get_graph()
    except RuntimeError as e:
        raise HTTPException(status_code=503, detail=str(e)) from e


# ---------------- 契约接口 ----------------

@router.post("/start")
async def interview_start(
    req: StartRequest,
    x_user_id: int = Header(...),
    x_ai_provider: str = Header(""),
    x_ai_key: str = Header(""),
    x_ai_model: str = Header(""),
    x_ai_base_url: str = Header(""),
    x_ai_key_id: int | None = Header(None),
):
    """启动/恢复一场面试（建 LangGraph thread）。thread_id = interview-{sessionId}。

    全新会话：SSE 流式输出开场白 + 自我介绍邀请，至 wait_user 暂停。
    已存在会话：SSE 只回放当前阶段摘要（配合 /state 与 Java 侧消息历史续面）。
    """
    graph = await _require_graph()
    thread_id = f"interview-{req.session_id}"
    config = _config(thread_id)
    snapshot = await graph.aget_state(config)

    if snapshot.values or snapshot.next:
        _ensure_owner(snapshot, x_user_id)
        if not snapshot.values.get("finished") and _waiting_for(snapshot) == "none":
            # 上次执行中断在节点中间（客户端断连 / LLM 失败）：按重试语义处理
            # 从 checkpoint 续跑——重跑被中断的节点直至下一个等待点
            logger.info("interview start re-drive stuck thread=%s stage=%s",
                        thread_id, snapshot.values.get("stage"))
            return await _sse_from_graph(
                graph, config, None,
                byok=_byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url, x_ai_key_id),
                user_id=x_user_id, key_id=x_ai_key_id,
                lock=_thread_lock(thread_id),
            )
        logger.info("interview start resumed, thread=%s stage=%s", thread_id, snapshot.values.get("stage"))

        return _snapshot_stream(snapshot)

    logger.info("interview start new, thread=%s type=%s questions=%s",
                thread_id, req.interview_type, len(req.preselected_questions))
    if req.user_id != x_user_id:
        raise HTTPException(status_code=403, detail="请求用户与会话用户不一致")
    try:
        initial_state = _build_initial_state(req, thread_id)
    except InterviewStartValidationError as e:
        raise HTTPException(status_code=400, detail=str(e)) from e
    return await _sse_from_graph(
        graph, config, initial_state,
        byok=_byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url, x_ai_key_id),
        user_id=x_user_id, key_id=x_ai_key_id,
        lock=_thread_lock(thread_id),
    )


@router.get("/{thread_id}/state")
async def interview_state(
    thread_id: str,
    x_user_id: int = Header(...),
):
    """查询图当前阶段摘要 + 等待状态 + interrupt 载荷（断线恢复用）"""
    graph = await _require_graph()
    snapshot = await graph.aget_state(_config(thread_id))
    if not snapshot.values:
        raise HTTPException(status_code=404, detail="面试会话不存在")
    _ensure_owner(snapshot, x_user_id)
    data = _summary(snapshot.values)
    data["waitingFor"] = _waiting_for(snapshot)
    intr = _pending_interrupt(snapshot)
    if intr is not None:
        data["interrupt"] = intr
    return ok(data)


@router.post("/{thread_id}/message")
async def interview_message(
    thread_id: str,
    req: MessageRequest,
    x_user_id: int = Header(...),
    x_ai_provider: str = Header(""),
    x_ai_key: str = Header(""),
    x_ai_model: str = Header(""),
    x_ai_base_url: str = Header(""),
    x_ai_key_id: int | None = Header(None),
):
    """用户发言（每轮对话 = 一次 human-in-the-loop 恢复）"""
    graph, snapshot = await _snapshot_or_404(thread_id, x_user_id)
    request_id = req.request_id.strip()
    processed = {
        str(item) for item in (snapshot.values.get("processed_message_ids") or [])
        if str(item)
    }
    if request_id and request_id in processed:
        logger.info("duplicate message ignored, thread=%s requestId=%s", thread_id, request_id)
        return _snapshot_stream(snapshot, duplicate=True)
    waiting = _waiting_for(snapshot)
    if waiting not in ("message", "closing_question"):
        if snapshot.values.get("finished"):
            raise HTTPException(status_code=409, detail="面试已结束")
        raise HTTPException(status_code=409, detail=f"当前不在等待用户发言（等待: {waiting}），可调用 /start 续跑中断的面试")
    return await _sse_from_graph(
        graph, _config(thread_id),
        Command(resume={"action": "message", "content": req.content, "requestId": req.request_id}),
        byok=_byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url, x_ai_key_id),
        user_id=x_user_id, key_id=x_ai_key_id,
        lock=_thread_lock(thread_id),
    )


@router.post("/{thread_id}/code-result")
async def interview_code_result(
    thread_id: str,
    req: CodeResultRequest,
    x_user_id: int = Header(...),
    x_ai_provider: str = Header(""),
    x_ai_key: str = Header(""),
    x_ai_model: str = Header(""),
    x_ai_base_url: str = Header(""),
    x_ai_key_id: int | None = Header(None),
):
    """回填判题结果（judge 产出由 interview-service 转发），恢复图执行。

    judgeResult 建议含 result/passedCases/totalCases/timeMs/memoryKb/code/language。
    """
    graph, snapshot = await _snapshot_or_404(thread_id, x_user_id)
    waiting = _waiting_for(snapshot)
    if waiting != "code":
        if snapshot.values.get("finished"):
            raise HTTPException(status_code=409, detail="面试已结束")
        raise HTTPException(status_code=409, detail=f"当前不在算法环节等待判题（等待: {waiting}）")
    resume = {"action": req.action}
    if req.judge_result is not None:
        resume["judgeResult"] = req.judge_result.model_dump(by_alias=True, exclude_none=True)
    return await _sse_from_graph(
        graph, _config(thread_id), Command(resume=resume),
        byok=_byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url, x_ai_key_id),
        user_id=x_user_id, key_id=x_ai_key_id,
        lock=_thread_lock(thread_id),
    )


@router.post("/{thread_id}/end")
async def interview_end(
    thread_id: str,
    x_user_id: int = Header(...),
    x_ai_provider: str = Header(""),
    x_ai_key: str = Header(""),
    x_ai_model: str = Header(""),
    x_ai_base_url: str = Header(""),
    x_ai_key_id: int | None = Header(None),
):
    """主动结束：跳过剩余题目直接收尾（跳过反问邀请，直接输出结束语）"""
    graph, snapshot = await _snapshot_or_404(thread_id, x_user_id)
    if snapshot.values.get("finished"):
        return ok({**_summary(snapshot.values), "waitingFor": "none"})
    waiting = _waiting_for(snapshot)
    if waiting == "none":
        raise HTTPException(status_code=409, detail="面试不在可结束的等待状态")
    return await _sse_from_graph(
        graph, _config(thread_id), Command(resume={"action": "end"}),
        byok=_byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url, x_ai_key_id),
        user_id=x_user_id, key_id=x_ai_key_id,
        lock=_thread_lock(thread_id),
    )
