"""请求级上下文：BYOK 四要素与 LLM 工厂注入

安全设计：BYOK Key 只经 contextvar 存在于单次请求处理期间，绝不写入
InterviewState —— state 会随 checkpoint 持久化到 Redis，明文 Key 不能落盘。

测试注入：set_llm_factory 覆盖真实工厂（mock LLM 跑全图测试用）。
"""
import logging
from contextvars import ContextVar
from typing import Any, Callable

from app.llm import get_chat_model

logger = logging.getLogger("ai-service.interview.context")

# 双 Agent 隔离标记：提问官 token 流外发，评分官静默
TAG_INTERVIEWER = "interviewer"
TAG_CRITIQUE = "critique"

# BYOK 四要素（{keyId, provider, apiKey, baseUrl, modelName}）
_byok_key: ContextVar[dict | None] = ContextVar("interview_byok_key", default=None)

# 测试用 LLM 工厂：factory("interviewer") / factory("critique", schema)
_llm_factory: ContextVar[Callable[..., Any] | None] = ContextVar("interview_llm_factory", default=None)


def set_byok_key(key: dict | None) -> None:
    """在请求任务上下文内注入 BYOK 四要素（api 层调用）"""
    _byok_key.set(key)


def set_llm_factory(factory: Callable[..., Any] | None) -> None:
    """覆盖 LLM 工厂（仅测试用）；传 None 恢复真实工厂"""
    _llm_factory.set(factory)


def current_model_name() -> str | None:
    """评分记录只保存模型标识，不保存任何 Key 材料。"""
    if _llm_factory.get() is not None:
        return "mock"
    return (_byok_key.get() or {}).get("modelName")


def interviewer_llm():
    """提问官模型：对话型参数（温度 0.7 / 1024 tokens），打 interviewer 标签"""
    factory = _llm_factory.get()
    if factory is not None:
        return factory("interviewer")
    key = _byok_key.get() or {}
    return get_chat_model(key, temperature=0.7, max_tokens=1024).with_config(tags=[TAG_INTERVIEWER])


def critique_llm(schema):
    """评分官模型：结构化输出（温度 0 / 512 tokens），打 critique 标签（不外发）"""
    factory = _llm_factory.get()
    if factory is not None:
        return factory("critique", schema)
    key = _byok_key.get() or {}
    return (
        get_chat_model(key, temperature=0.0, max_tokens=512)
        # DeepSeek 等 OpenAI 兼容服务不支持 json_schema/tool_choice；
        # json_mode 只要求 JSON object，Schema 由 _critique 补充到系统提示中。
        .with_structured_output(schema, method="json_mode")
        .with_config(tags=[TAG_CRITIQUE])
    )
