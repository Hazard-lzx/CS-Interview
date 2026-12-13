"""BYOK LLM 适配层

- 四要素（provider/apiKey/baseUrl/modelName）→ LangChain ChatOpenAI 实例，LRU 缓存复用底层连接池
- 所有 LLM 调用统一走此层：非流式 ainvoke / 流式 astream（stream_usage=True 统一取回 token 用量）
- 缓存 key 使用 apiKey 摘要（明文 Key 只存在于 ChatOpenAI 实例内部，日志严禁输出）
- LangGraph 面试官 Agent 直接复用 get_chat_model 产出模型实例
"""
import hashlib
import logging
from collections import OrderedDict

from langchain_core.messages import AIMessage, BaseMessageChunk
from langchain_openai import ChatOpenAI

from app.config import settings

logger = logging.getLogger("ai-service.llm")

# 缓存上限：BYOK 多用户多 Key 场景，32 个不同四要素组合足够热路径复用
_MAX_CACHE = 32

# cache_key(tuple) -> ChatOpenAI（基础实例，未绑定调用参数）
_model_cache: OrderedDict[tuple, ChatOpenAI] = OrderedDict()


def _cache_key(key: dict) -> tuple:
    """apiKey 摘要 + provider + baseUrl + model；同四要素命中同一实例"""
    digest = hashlib.sha256((key.get("apiKey") or "").encode()).hexdigest()[:16]
    return (
        digest,
        key.get("provider") or "",
        key.get("baseUrl") or "",
        key.get("modelName") or "",
    )


def get_chat_model(key: dict, *, temperature: float = 0.7, max_tokens: int | None = None):
    """按四要素取 ChatOpenAI（缓存复用），再绑定本次调用参数（bind 极轻量）"""
    ck = _cache_key(key)
    model = _model_cache.get(ck)
    if model is None:
        model = ChatOpenAI(
            api_key=key.get("apiKey") or "",
            base_url=key.get("baseUrl") or None,
            model=key.get("modelName") or "",
            timeout=settings.llm_timeout_seconds,
            max_retries=0,
            # 流式时最后一块 chunk 带 usage_metadata（OpenAI stream_options.include_usage）
            stream_usage=True,
        )
        _model_cache[ck] = model
        if len(_model_cache) > _MAX_CACHE:
            _model_cache.popitem(last=False)
        logger.info("chat model created, provider=%s model=%s cache_size=%s",
                    key.get("provider"), key.get("modelName"), len(_model_cache))
    else:
        _model_cache.move_to_end(ck)
    kwargs = {"temperature": temperature}
    if max_tokens is not None:
        kwargs["max_tokens"] = max_tokens
    return model.bind(**kwargs)


def usage_of(msg: AIMessage | BaseMessageChunk | None) -> tuple[int, int]:
    """从模型输出提取 (tokenIn, tokenOut)；无用量元数据时返回 (0, 0)"""
    meta = getattr(msg, "usage_metadata", None) or {}
    return int(meta.get("input_tokens") or 0), int(meta.get("output_tokens") or 0)
