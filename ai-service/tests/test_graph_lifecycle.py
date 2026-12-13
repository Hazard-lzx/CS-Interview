"""面试 Checkpointer 初始化重试与关闭测试。"""
import asyncio
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from app.interview import graph as interview_graph


class FakeSaver:
    def __init__(self, *, fail_setup: bool = False):
        self._owns_its_client = True
        self._redis = SimpleNamespace(aclose=AsyncMock())
        self.asetup = AsyncMock(side_effect=RuntimeError("redis unavailable") if fail_setup else None)


@pytest.mark.asyncio
async def test_get_graph_retries_initialization_after_startup_failure(monkeypatch):
    failed_saver = FakeSaver(fail_setup=True)
    ready_saver = FakeSaver()
    savers = iter([failed_saver, ready_saver])
    expected_graph = object()

    monkeypatch.setattr(interview_graph, "_graph", None)
    monkeypatch.setattr(interview_graph, "_saver", None)
    monkeypatch.setattr(interview_graph, "_init_lock", asyncio.Lock())
    monkeypatch.setattr(interview_graph, "AsyncRedisSaver", lambda **kwargs: next(savers))
    monkeypatch.setattr(interview_graph, "build_graph", lambda saver: expected_graph)

    assert await interview_graph.init_graph() is False
    failed_saver._redis.aclose.assert_awaited_once()

    assert await interview_graph.get_graph() is expected_graph
    ready_saver.asetup.assert_awaited_once()
    assert interview_graph._saver is ready_saver
    assert interview_graph._graph is expected_graph


@pytest.mark.asyncio
async def test_concurrent_initialization_creates_only_one_saver(monkeypatch):
    saver = FakeSaver()
    expected_graph = object()
    created = 0

    def factory(**kwargs):
        nonlocal created
        created += 1
        return saver

    monkeypatch.setattr(interview_graph, "_graph", None)
    monkeypatch.setattr(interview_graph, "_saver", None)
    monkeypatch.setattr(interview_graph, "_init_lock", asyncio.Lock())
    monkeypatch.setattr(interview_graph, "AsyncRedisSaver", factory)
    monkeypatch.setattr(interview_graph, "build_graph", lambda checkpointer: expected_graph)

    results = await asyncio.gather(
        interview_graph.init_graph(),
        interview_graph.init_graph(),
        interview_graph.init_graph(),
    )

    assert results == [True, True, True]
    assert created == 1
    saver.asetup.assert_awaited_once()


@pytest.mark.asyncio
async def test_close_graph_closes_redis_attribute(monkeypatch):
    saver = FakeSaver()
    monkeypatch.setattr(interview_graph, "_graph", object())
    monkeypatch.setattr(interview_graph, "_saver", saver)
    monkeypatch.setattr(interview_graph, "_init_lock", asyncio.Lock())

    await interview_graph.close_graph()

    saver._redis.aclose.assert_awaited_once()
    assert interview_graph._saver is None
    assert interview_graph._graph is None
