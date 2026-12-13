"""面试 API 用户归属与 thread 串行锁测试。"""
import asyncio
from types import SimpleNamespace

import pytest
from fastapi import HTTPException

from app.interview import api


class StateGraph:
    def __init__(self, values):
        self.values = values

    async def aget_state(self, config):
        return SimpleNamespace(values=self.values, next=("wait_user",), tasks=[])


@pytest.mark.asyncio
async def test_state_rejects_different_user(monkeypatch):
    graph = StateGraph({"user_id": "1", "stage": "bagu"})

    async def fake_get_graph():
        return graph

    monkeypatch.setattr(api, "get_graph", fake_get_graph)

    with pytest.raises(HTTPException) as exc_info:
        await api.interview_state("interview-1", x_user_id=2)

    assert exc_info.value.status_code == 403


@pytest.mark.asyncio
async def test_same_thread_streams_are_serialized(monkeypatch):
    monkeypatch.setattr(
        api,
        "settings",
        api.settings.model_copy(update={"sse_queue_maxsize": 16}),
    )
    started = asyncio.Event()
    release = asyncio.Event()
    second_started = asyncio.Event()
    calls = 0

    class BlockingGraph:
        async def astream_events(self, graph_input, config, version):
            nonlocal calls
            calls += 1
            if calls == 1:
                started.set()
                await release.wait()
            else:
                second_started.set()
            yield {
                "event": "on_custom_event",
                "name": "stage",
                "data": {"stage": "test"},
                "tags": [],
            }

    lock = asyncio.Lock()
    first = await api._sse_from_graph(
        BlockingGraph(),
        {"configurable": {"thread_id": "thread-1"}},
        None,
        byok={},
        user_id=None,
        key_id=None,
        lock=lock,
    )
    second = await api._sse_from_graph(
        BlockingGraph(),
        {"configurable": {"thread_id": "thread-1"}},
        None,
        byok={},
        user_id=None,
        key_id=None,
        lock=lock,
    )

    async def consume(response):
        return [chunk async for chunk in response.body_iterator]

    first_task = asyncio.create_task(consume(first))
    await asyncio.wait_for(started.wait(), timeout=1)
    second_task = asyncio.create_task(consume(second))
    await asyncio.sleep(0.05)
    assert second_started.is_set() is False

    release.set()
    await asyncio.gather(first_task, second_task)
    assert second_started.is_set()
