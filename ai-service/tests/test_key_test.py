"""Key 连通性测试必须释放独立 AsyncOpenAI client。"""
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from app import main
from app.schemas import KeyTestRequest


def _request() -> KeyTestRequest:
    return KeyTestRequest.model_validate({
        "provider": "deepseek",
        "apiKey": "sk-test-secret",
        "baseUrl": "https://api.deepseek.com",
        "modelName": "deepseek-chat",
    })


def _fake_client(create: AsyncMock):
    class FakeClient:
        def __init__(self):
            self.exit_count = 0
            self.chat = SimpleNamespace(
                completions=SimpleNamespace(create=create),
            )

        async def __aenter__(self):
            return self

        async def __aexit__(self, exc_type, exc, traceback):
            self.exit_count += 1
            return False

    return FakeClient()


@pytest.mark.asyncio
async def test_key_test_closes_client_after_success(monkeypatch):
    create = AsyncMock(return_value=SimpleNamespace(
        usage=SimpleNamespace(prompt_tokens=3, completion_tokens=1),
    ))
    client = _fake_client(create)
    monkeypatch.setattr("openai.AsyncOpenAI", lambda **kwargs: client)

    result = await main.test_key(_request())

    assert result["data"]["ok"] is True
    assert client.exit_count == 1


@pytest.mark.asyncio
async def test_key_test_closes_client_after_failure(monkeypatch):
    create = AsyncMock(side_effect=RuntimeError("connection failed"))
    client = _fake_client(create)
    monkeypatch.setattr("openai.AsyncOpenAI", lambda **kwargs: client)

    result = await main.test_key(_request())

    assert result["data"]["ok"] is False
    assert client.exit_count == 1
