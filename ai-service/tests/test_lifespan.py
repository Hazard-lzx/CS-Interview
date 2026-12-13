"""FastAPI lifespan 初始化与清理顺序。"""
from types import SimpleNamespace
from unittest.mock import AsyncMock

import pytest

from app import main
from app.interview import graph as interview_graph


@pytest.mark.asyncio
async def test_lifespan_initializes_and_closes_graph(monkeypatch):
    cleanup = AsyncMock()
    monkeypatch.setattr(main, "settings", SimpleNamespace(kafka_consumer_enabled=False))
    monkeypatch.setattr(main.kafka_io, "stop_producer", AsyncMock())
    monkeypatch.setattr(interview_graph, "init_graph", AsyncMock(return_value=True))
    monkeypatch.setattr(interview_graph, "close_graph", cleanup)
    close_http = AsyncMock()
    monkeypatch.setattr(main, "close_http_client", close_http)
    main.app.state.interview_graph_ready = False

    async with main.lifespan(main.app):
        assert main.app.state.interview_graph_ready is True

    cleanup.assert_awaited_once()
    close_http.assert_awaited_once()
