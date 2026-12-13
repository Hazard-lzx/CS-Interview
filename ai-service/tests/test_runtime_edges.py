"""LLM 缓存、流式 usage 与消息角色边界测试。"""
from unittest.mock import AsyncMock

import pytest
from fastapi import HTTPException
from langchain_core.messages import AIMessage, AIMessageChunk, HumanMessage

from app import main
from app.common import require_internal_token, to_lc_messages
from app.llm import _cache_key
from app.schemas import ChatMessage, ChatStreamRequest


def test_llm_cache_key_includes_provider():
    base = {
        "apiKey": "sk-test-secret",
        "baseUrl": "https://api.example.com",
        "modelName": "model-a",
    }

    assert _cache_key({**base, "provider": "openai"}) != _cache_key({
        **base,
        "provider": "deepseek",
    })


def test_chat_roles_use_assistant_message_and_reject_unknown_fallback():
    messages = to_lc_messages([
        ChatMessage(role="user", content="hello"),
        ChatMessage(role="assistant", content="world"),
    ])

    assert isinstance(messages[0], HumanMessage)
    assert isinstance(messages[1], AIMessage)
    with pytest.raises(ValueError):
        to_lc_messages([type("Msg", (), {"role": "tool", "content": "x"})()])


@pytest.mark.asyncio
async def test_chat_stream_reports_usage_after_midstream_failure(monkeypatch):
    class BrokenModel:
        async def astream(self, messages):
            yield AIMessageChunk(
                content="部分",
                usage_metadata={"input_tokens": 3, "output_tokens": 1, "total_tokens": 4},
            )
            raise RuntimeError("connection reset")

    usage = AsyncMock()
    monkeypatch.setattr(main, "get_chat_model", lambda *args, **kwargs: BrokenModel())
    monkeypatch.setattr(main, "report_usage", usage)
    request = ChatStreamRequest.model_validate({
        "messages": [{"role": "user", "content": "hello"}],
    })

    response = await main.chat_stream(
        request,
        x_user_id=1,
        x_ai_provider="deepseek",
        x_ai_key="sk-test-secret",
        x_ai_model="deepseek-chat",
        x_ai_base_url="https://api.deepseek.com",
        x_ai_key_id=7,
    )
    frames = [chunk async for chunk in response.body_iterator]

    assert any("event: error" in str(frame) for frame in frames)
    usage.assert_awaited_once_with(1, 7, 3, 1)


def test_internal_token_uses_constant_time_failure_path():
    with pytest.raises(HTTPException) as exc_info:
        require_internal_token("wrong-token")

    assert exc_info.value.status_code == 403
