"""内部服务非 JSON 响应的异常降级测试。"""
import asyncio
from unittest.mock import AsyncMock

import httpx
import pytest

from app import internal


def _mock_client(response: httpx.Response) -> AsyncMock:
    client = httpx.AsyncClient(
        transport=httpx.MockTransport(lambda request: response),
    )
    return AsyncMock(return_value=client)


@pytest.mark.asyncio
async def test_internal_http_client_is_reused_and_closed(monkeypatch):
    class FakeClient:
        def __init__(self):
            self.aclose = AsyncMock()

    fake = FakeClient()
    monkeypatch.setattr(internal, "_http_client", None)
    monkeypatch.setattr(internal, "_http_client_lock", asyncio.Lock())
    monkeypatch.setattr(internal.httpx, "AsyncClient", lambda **kwargs: fake)

    first = await internal.get_http_client()
    second = await internal.get_http_client()
    await internal.close_http_client()

    assert first is second is fake
    fake.aclose.assert_awaited_once()
    assert internal._http_client is None


@pytest.mark.asyncio
async def test_resolve_key_non_json_200_is_transient(monkeypatch):
    monkeypatch.setattr(
        internal,
        "get_http_client",
        _mock_client(httpx.Response(200, text="<html>gateway response</html>")),
    )

    with pytest.raises(internal.TransientInternalError) as exc_info:
        await internal.resolve_key(1)

    assert "HTTP 200" in str(exc_info.value)
    assert "gateway response" in str(exc_info.value)


@pytest.mark.asyncio
@pytest.mark.parametrize(
    "callback,payload",
    [
        (internal.post_internal_report, {"sessionId": 1, "status": 1}),
        (internal.post_resume_parse_result, {"resumeId": 1, "status": 1}),
    ],
)
async def test_callbacks_non_json_200_are_transient(monkeypatch, callback, payload):
    monkeypatch.setattr(
        internal,
        "get_http_client",
        _mock_client(httpx.Response(200, text="proxy error")),
    )

    with pytest.raises(internal.TransientInternalError) as exc_info:
        await callback(payload)

    assert "HTTP 200" in str(exc_info.value)
    assert "proxy error" in str(exc_info.value)


@pytest.mark.asyncio
async def test_usage_record_non_json_is_best_effort(monkeypatch):
    monkeypatch.setattr(
        internal,
        "get_http_client",
        _mock_client(httpx.Response(200, text="not-json")),
    )

    await internal.report_usage(1, 2, 3, 4)


@pytest.mark.asyncio
async def test_resolve_key_json_array_is_transient(monkeypatch):
    monkeypatch.setattr(
        internal,
        "get_http_client",
        _mock_client(httpx.Response(200, json=[{"code": 0}])),
    )

    with pytest.raises(internal.TransientInternalError):
        await internal.resolve_key(1)
