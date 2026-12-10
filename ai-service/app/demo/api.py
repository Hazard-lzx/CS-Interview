"""Demo HTTP 接口层

对外只暴露两类接口：会话管理与 SSE 对话流。与生产 /ai/interview/* 的差别：
- 不需要 X-Internal-Token（Demo 直接面向浏览器）
- 不需要先由 Java 组卷，创建会话时这里自己组卷
- 会话 id 用自增主键，thread_id 由后端生成
"""
import asyncio
import logging

from fastapi import APIRouter, Header, HTTPException
from fastapi.responses import StreamingResponse
from langgraph.types import Command
from pydantic import BaseModel, Field

from app.common import sse_event
from app.demo import engine, questions, store
from app.interview.api import StartRequest, _build_initial_state

logger = logging.getLogger("ai-service.demo.api")

router = APIRouter(prefix="/api")

_SSE_HEADERS = {"Cache-Control": "no-cache", "X-Accel-Buffering": "no"}


# ---------------- 请求模型 ----------------

class CreateRequest(BaseModel):
    position: str = "backend"
    interview_type: str = Field("technical", alias="interviewType")
    difficulty: int = 2
    question_count: int = Field(5, alias="questionCount")
    coding_enabled: bool = Field(True, alias="codingEnabled")

    model_config = {"populate_by_name": True}


class MessageRequest(BaseModel):
    content: str


class CodeRequest(BaseModel):
    action: str = "submit"  # submit / skip / end
    code: str = ""
    language: str = "java"

    model_config = {"populate_by_name": True}


# ---------------- BYOK ----------------

def _byok(provider: str, api_key: str, model: str, base_url: str) -> dict:
    """请求头四要素 → get_chat_model 入参。Demo 每次请求都带，不落库不落 state。"""
    if not api_key or not model:
        raise HTTPException(status_code=422, detail="请先在页面上填写 API Key 与模型名")
    return {
        "keyId": None,
        "provider": provider or "openai",
        "apiKey": api_key,
        "baseUrl": base_url or "",
        "modelName": model,
    }


async def _session_or_404(session_id: int) -> dict:
    session = await store.get_session(session_id)
    if session is None:
        raise HTTPException(status_code=404, detail="面试不存在")
    return session


def _sse_response(session_id: int, gen) -> StreamingResponse:
    """把引擎事件流转成 SSE，同时把面试官的完整发言补进消息表。

    生产链路里这条发言由 Java 侧落库，Demo 没有 Java，就在流结束时自己写。
    """

    async def body():
        async for name, data in gen:
            if name == "__assistant":
                if data.get("text"):
                    await store.append_message(session_id, "assistant", data["text"], data.get("stage"))
                continue
            if name == "final":
                await store.finish_session(session_id)
            yield sse_event(name, data)

    return StreamingResponse(body(), media_type="text/event-stream", headers=_SSE_HEADERS)


async def _locked(gen, lock: asyncio.Lock):
    """串行化同一场面试。锁要持有到流消费完，所以包在生成器里——
    放到端点函数中用 async with 会在 return 时立即释放，等于没加。"""
    async with lock:
        async for item in gen:
            yield item


# ---------------- 元信息 ----------------

@router.get("/meta")
async def meta():
    """前端下拉框选项 + 当前图是否就绪"""
    return {
        "positions": questions.POSITIONS,
        "interviewTypes": questions.INTERVIEW_TYPES,
        "difficulties": questions.DIFFICULTIES,
        "ready": engine.get_graph() is not None,
    }


# ---------------- 会话 CRUD ----------------

@router.post("/interviews")
async def create_interview(req: CreateRequest):
    """组卷 + 落库。此时不调 LLM，开场白等前端连上 /stream 才生成。"""
    paper = questions.build_paper(
        position=req.position,
        interview_type=req.interview_type,
        difficulty=req.difficulty,
        count=req.question_count,
        coding_enabled=req.coding_enabled,
    )
    created = await store.create_session(
        position=req.position,
        interview_type=req.interview_type,
        difficulty=req.difficulty,
        paper=paper,
    )
    logger.info("demo interview created id=%s thread=%s questions=%s",
                created["id"], created["threadId"], len(paper))
    return {**created, "paper": paper}


@router.get("/interviews")
async def list_interviews():
    return {"items": await store.list_sessions()}


@router.get("/interviews/{session_id}")
async def get_interview(session_id: int):
    """会话详情：基本信息 + 全部消息 + 图当前阶段（刷新页面后恢复界面用）"""
    session = await _session_or_404(session_id)
    messages = await store.list_messages(session_id)
    snapshot = await engine.snapshot_of(session["threadId"])
    state = engine.status_of(snapshot) if snapshot.values else {"waitingFor": "none"}
    state["started"] = bool(snapshot.values)
    return {**session, "messages": messages, "state": state}


@router.delete("/interviews/{session_id}")
async def delete_interview(session_id: int):
    await _session_or_404(session_id)
    await store.delete_session(session_id)
    return {"ok": True}


# ---------------- SSE 对话 ----------------

@router.get("/interviews/{session_id}/stream")
async def stream_interview(
    session_id: int,
    x_ai_provider: str = Header("", alias="X-AI-Provider"),
    x_ai_key: str = Header("", alias="X-AI-Key"),
    x_ai_model: str = Header("", alias="X-AI-Model"),
    x_ai_base_url: str = Header("", alias="X-AI-Base-Url"),
):
    """建立对话流。

    三种走向，与生产 /ai/interview/start 一致：
    - 全新会话：跑初始状态，流式输出开场白直到自我介绍等待点
    - 已存在且停在等待点：只回放阶段摘要（历史消息由 /interviews/{id} 提供）
    - 已存在但停在节点中间（上次中断）：从 checkpoint 续跑
    """
    session = await _session_or_404(session_id)
    byok = _byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url)
    thread_id = session["threadId"]
    snapshot = await engine.snapshot_of(thread_id)

    lock = engine.lock_of(thread_id)
    if snapshot.values or snapshot.next:
        status = engine.status_of(snapshot)
        if not snapshot.values.get("finished") and status["waitingFor"] == "none":
            logger.info("demo stream re-drive thread=%s", thread_id)
            return _sse_response(session_id, _locked(engine.run_stream(thread_id, None, byok), lock))

        async def replay():
            yield "stage", status
            if status["waitingFor"] == "code" and status.get("interrupt"):
                yield "interrupt", status["interrupt"]
            yield "message_done", {"tokenIn": 0, "tokenOut": 0}

        return _sse_response(session_id, replay())

    req = StartRequest(
        session_id=session_id,
        user_id=1,
        position_type=session["position"],
        interview_type=session["interviewType"],
        difficulty=session["difficulty"],
        question_count=session["questionCount"],
        config={"codingEnabled": any(q.get("type") == 3 for q in session["paper"]),
                "followupMax": 2},
        preselected_questions=session["paper"],
    )
    state = _build_initial_state(req, thread_id)
    return _sse_response(session_id, _locked(engine.run_stream(thread_id, state, byok), lock))


@router.post("/interviews/{session_id}/message")
async def post_message(
    session_id: int,
    req: MessageRequest,
    x_ai_provider: str = Header("", alias="X-AI-Provider"),
    x_ai_key: str = Header("", alias="X-AI-Key"),
    x_ai_model: str = Header("", alias="X-AI-Model"),
    x_ai_base_url: str = Header("", alias="X-AI-Base-Url"),
):
    """用户发言：落库后恢复图执行，流式返回面试官回应"""
    session = await _session_or_404(session_id)
    if not req.content.strip():
        raise HTTPException(status_code=422, detail="发言内容不能为空")
    byok = _byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url)
    thread_id = session["threadId"]
    snapshot = await engine.snapshot_of(thread_id)
    status = engine.status_of(snapshot)
    if status["waitingFor"] not in ("message", "closing_question"):
        if snapshot.values.get("finished"):
            raise HTTPException(status_code=409, detail="面试已结束")
        raise HTTPException(status_code=409, detail=f"当前不在等待发言（等待: {status['waitingFor']}）")

    await store.append_message(session_id, "user", req.content, snapshot.values.get("stage"))

    gen = engine.run_stream(
        thread_id,
        Command(resume={"action": "message", "content": req.content}),
        byok,
    )
    return _sse_response(session_id, _locked(gen, engine.lock_of(thread_id)))


@router.post("/interviews/{session_id}/code")
async def post_code(
    session_id: int,
    req: CodeRequest,
    x_ai_provider: str = Header("", alias="X-AI-Provider"),
    x_ai_key: str = Header("", alias="X-AI-Key"),
    x_ai_model: str = Header("", alias="X-AI-Model"),
    x_ai_base_url: str = Header("", alias="X-AI-Base-Url"),
):
    """算法环节提交。

    Demo 没有沙箱判题服务，所以把代码原样交给评分官做代码点评（复杂度/边界/可读性），
    判题结果标为 UNVERIFIED —— 生产链路这里会带上真实用例通过数与耗时。
    """
    session = await _session_or_404(session_id)
    if req.action not in ("submit", "skip", "end"):
        raise HTTPException(status_code=422, detail="action 必须为 submit/skip/end")
    byok = _byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url)
    thread_id = session["threadId"]
    snapshot = await engine.snapshot_of(thread_id)
    status = engine.status_of(snapshot)
    if status["waitingFor"] != "code":
        if snapshot.values.get("finished"):
            raise HTTPException(status_code=409, detail="面试已结束")
        raise HTTPException(status_code=409, detail=f"当前不在算法环节（等待: {status['waitingFor']}）")

    resume: dict = {"action": req.action}
    if req.action == "submit":
        resume["judgeResult"] = {
            "result": "UNVERIFIED",
            "code": req.code,
            "language": req.language,
            "error": "Demo 模式未接沙箱判题，仅基于代码内容点评",
        }
    # 提交的代码也进消息表，报告和页面回看时能看到
    if req.action == "submit" and req.code.strip():
        await store.append_message(
            session_id, "user",
            f"[{req.language} 代码提交]\n```{req.language}\n{req.code}\n```",
            "coding",
        )

    gen = engine.run_stream(thread_id, Command(resume=resume), byok)
    return _sse_response(session_id, _locked(gen, engine.lock_of(thread_id)))


@router.post("/interviews/{session_id}/end")
async def end_interview(
    session_id: int,
    x_ai_provider: str = Header("", alias="X-AI-Provider"),
    x_ai_key: str = Header("", alias="X-AI-Key"),
    x_ai_model: str = Header("", alias="X-AI-Model"),
    x_ai_base_url: str = Header("", alias="X-AI-Base-Url"),
):
    """提前结束：跳过剩余题目直接收尾"""
    session = await _session_or_404(session_id)
    byok = _byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url)
    thread_id = session["threadId"]
    snapshot = await engine.snapshot_of(thread_id)
    if snapshot.values.get("finished"):
        return _sse_response(session_id, _noop())

    gen = engine.run_stream(thread_id, Command(resume={"action": "end"}), byok)
    return _sse_response(session_id, _locked(gen, engine.lock_of(thread_id)))


async def _noop():
    yield "stage", {"finished": True, "waitingFor": "none"}


# ---------------- 评估报告 ----------------

@router.post("/interviews/{session_id}/report")
async def generate_report(
    session_id: int,
    x_ai_provider: str = Header("", alias="X-AI-Provider"),
    x_ai_key: str = Header("", alias="X-AI-Key"),
    x_ai_model: str = Header("", alias="X-AI-Model"),
    x_ai_base_url: str = Header("", alias="X-AI-Base-Url"),
):
    """基于整场对话生成结构化报告（维度分 + 亮点 + 短板 + 学习建议）"""
    session = await _session_or_404(session_id)
    byok = _byok(x_ai_provider, x_ai_key, x_ai_model, x_ai_base_url)

    if session.get("report"):
        return {"cached": True, "report": session["report"]}

    try:
        report = await engine.generate_report(session["threadId"], byok)
    except Exception as e:  # noqa: BLE001 - 失败原因直接回给页面
        logger.warning("demo report failed id=%s: %s", session_id, e)
        raise HTTPException(status_code=502, detail=f"报告生成失败: {e}") from e

    await store.save_report(session_id, report.get("overallScore"), report)
    return {"cached": False, "report": report}
