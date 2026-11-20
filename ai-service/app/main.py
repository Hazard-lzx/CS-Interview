"""CS Interview ai-service（Python 侧）

M2 最小骨架：X-Internal-Token 内网鉴权 + /ai/keys/test Key 连通性测试。
M4 扩展：八股简答评分（Kafka 消费 ai.quiz.evaluate → P6 评分 → 回发 ai.quiz.result），
        另保留 HTTP 同步通道 POST /ai/quiz/evaluate 便于调试。
M5 扩展：BYOK 适配层（llm.py，LangChain ChatOpenAI + LRU 缓存）、通用 SSE 流式通道
        POST /ai/chat/stream（X-AI-* 四要素 Header）、Kafka 消费者框架（handler 注册表）、
        token 用量回传（user 服务 POST /internal/keys/usage-record）。
M6 扩展：LangGraph 双 Agent 面试官（app/interview/，Redis Checkpointer 断点恢复），
        面试编排接口 /ai/interview/*（03 文档 6.1 契约，SSE 事件协议同 4.2）。
"""
import asyncio
import contextlib
import logging
import time

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from app import kafka_io, settings
from app.common import ok, require_internal_token, sse_event, to_lc_messages  # noqa: F401 - 兼容旧引用
from app.internal import KeyResolveError, report_usage, resolve_key
from app.llm import get_chat_model, usage_of
from app.quiz_evaluate import EvaluateError, evaluate
from app import report_generate  # noqa: F401 - M7 m7-4：注册 ai.report.generate 消费者
from app import plan_generate  # noqa: F401 - M9：P8 周计划生成路由
from app import resume_parse  # noqa: F401 - M11：注册 ai.resume.parse 消费者

logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s [%(name)s] %(message)s")
logger = logging.getLogger("ai-service")

app = FastAPI(title="cs-interview ai-service", version="0.4.0")


class KeyTestRequest(BaseModel):
    """BYOK 四要素（来自 user 服务解密后的明文，仅内存使用）"""

    provider: str
    api_key: str = Field(alias="apiKey")
    base_url: str = Field(alias="baseUrl")
    model_name: str = Field(alias="modelName")

    model_config = {"populate_by_name": True}


class QuizEvaluateRequest(BaseModel):
    """简答评分 HTTP 调试通道（正式链路走 Kafka，载荷不含 BYOK 四要素）"""

    user_id: int = Field(alias="userId")
    question_title: str = Field(alias="questionTitle")
    reference_answer: str = Field(alias="referenceAnswer")
    user_answer: str = Field(alias="userAnswer")

    model_config = {"populate_by_name": True}


class ChatMessage(BaseModel):
    role: str  # system / user / assistant
    content: str


class ChatStreamRequest(BaseModel):
    """通用流式补全（M5 基建；M7 面试 SSE 编排在其上叠加 stage/interrupt 等业务事件）"""

    messages: list[ChatMessage]
    temperature: float = 0.7
    max_tokens: int | None = Field(None, alias="maxTokens")

    model_config = {"populate_by_name": True}


@app.on_event("startup")
async def startup() -> None:
    if settings.KAFKA_CONSUMER_ENABLED:
        # producer 启动与消费连接均为后台退避重试，broker 不可达不阻塞服务启动
        app.state.kafka_tasks = [
            asyncio.create_task(kafka_io.ensure_producer_loop()),
            asyncio.create_task(kafka_io.consume_loop()),
        ]
        logger.info("kafka background tasks scheduled, topics=%s", kafka_io.topics())
    # M6：面试图 + Redis Checkpointer（失败不阻塞启动，M5 接口照常可用）
    from app.interview import graph as interview_graph  # noqa: E402 - 延迟导入避免环

    if await interview_graph.init_graph():
        app.state.interview_graph_ready = True


@app.on_event("shutdown")
async def shutdown() -> None:
    for task in getattr(app.state, "kafka_tasks", []):
        task.cancel()
        with contextlib.suppress(asyncio.CancelledError):
            await task
    await kafka_io.stop_producer()
    from app.interview import graph as interview_graph  # noqa: E402 - 延迟导入避免环

    await interview_graph.close_graph()


@app.get("/health")
async def health():
    return ok({"service": "ai-service", "status": "UP"})


@app.post("/ai/keys/test", dependencies=[Depends(require_internal_token)])
async def test_key(req: KeyTestRequest):
    """Key 连通性测试：用该 Key 发一次最小补全，返回时延与 token 用量"""
    start = time.monotonic()
    try:
        # 每次测试独立 client（Key/baseUrl 可能不同；连通测试不复用业务缓存实例）
        from openai import AsyncOpenAI

        client = AsyncOpenAI(
            api_key=req.api_key,
            base_url=req.base_url,
            timeout=20.0,
            max_retries=0,
        )
        resp = await client.chat.completions.create(
            model=req.model_name,
            messages=[{"role": "user", "content": "ping"}],
            max_tokens=1,
        )
        latency_ms = int((time.monotonic() - start) * 1000)
        token_in = resp.usage.prompt_tokens if resp.usage else 0
        token_out = resp.usage.completion_tokens if resp.usage else 0
        # 日志只打 provider/模型/时延，严禁输出 api_key
        logger.info("key test ok provider=%s model=%s latency=%sms", req.provider, req.model_name, latency_ms)
        return ok({
            "ok": True,
            "latencyMs": latency_ms,
            "error": None,
            "tokenIn": token_in,
            "tokenOut": token_out,
        })
    except Exception as e:  # noqa: BLE001 - 连通测试需把失败原因透传给用户
        latency_ms = int((time.monotonic() - start) * 1000)
        logger.warning(
            "key test failed provider=%s model=%s latency=%sms error_type=%s",
            req.provider, req.model_name, latency_ms, type(e).__name__,
        )
        return ok({
            "ok": False,
            "latencyMs": latency_ms,
            # 异常消息不含 Key（SDK 不回显 Authorization），截断防止超长
            "error": str(e)[:500],
            "tokenIn": None,
            "tokenOut": None,
        })


@app.post("/ai/chat/stream", dependencies=[Depends(require_internal_token)])
async def chat_stream(
    req: ChatStreamRequest,
    x_user_id: int = Header(...),
    x_ai_provider: str = Header(""),
    x_ai_key: str = Header(""),
    x_ai_model: str = Header(...),
    x_ai_base_url: str = Header(""),
    x_ai_key_id: int | None = Header(None),
):
    """通用 SSE 流式补全（M5）：Java 侧传 BYOK 四要素 Header，token 流式外发（4.2 事件子集）。

    事件：token（增量文本）/ message_done（含 token 用量）/ error；完成后异步回传用量。
    """
    key = {
        "keyId": x_ai_key_id,
        "provider": x_ai_provider,
        "apiKey": x_ai_key,
        "baseUrl": x_ai_base_url,
        "modelName": x_ai_model,
    }
    if not req.messages:
        raise HTTPException(status_code=422, detail="messages 不能为空")
    model = get_chat_model(key, temperature=req.temperature, max_tokens=req.max_tokens)
    messages = to_lc_messages(req.messages)

    async def gen():
        token_in = token_out = 0
        try:
            async for chunk in model.astream(messages):
                if isinstance(chunk.content, str) and chunk.content:
                    yield sse_event("token", {"content": chunk.content})
                if chunk.usage_metadata:
                    token_in, token_out = usage_of(chunk)
        except Exception as e:  # noqa: BLE001 - 流中失败以 error 事件收尾
            logger.warning("chat stream failed: %s %s", type(e).__name__, str(e)[:200])
            yield sse_event("error", {"code": 50100, "message": f"LLM 调用失败: {type(e).__name__}"})
            return
        if x_ai_key_id is not None and (token_in or token_out):
            await report_usage(x_user_id, x_ai_key_id, token_in, token_out)
        yield sse_event("message_done", {"tokenIn": token_in, "tokenOut": token_out})

    return StreamingResponse(gen(), media_type="text/event-stream")


@app.post("/ai/quiz/evaluate", dependencies=[Depends(require_internal_token)])
async def quiz_evaluate_http(req: QuizEvaluateRequest):
    """简答评分 HTTP 同步通道（调试用；正式链路为 Kafka 异步）"""
    try:
        key = await resolve_key(req.user_id)
    except KeyResolveError as e:
        return ok({"error": str(e), "score": None})
    try:
        result = await evaluate(
            question_title=req.question_title,
            reference_answer=req.reference_answer,
            user_answer=req.user_answer,
            key=key,
            user_id=req.user_id,
        )
        return ok(result)
    except EvaluateError as e:
        return ok({"error": str(e), "score": None})


# M6：面试编排路由。放在文件末尾引入——interview.api 反向复用上面的
# ok()/sse_event()/require_internal_token（此时均已定义，无循环导入问题）
from app.interview import api as interview_api  # noqa: E402

app.include_router(interview_api.router)
app.include_router(plan_generate.router)
