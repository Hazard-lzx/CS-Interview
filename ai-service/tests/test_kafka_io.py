"""Kafka 消费可靠性：重试、DLQ 与 handler 异常不再被静默吞掉。"""
import asyncio
import json
from types import SimpleNamespace

import pytest

from app import kafka_io
from app.config import settings


@pytest.fixture(autouse=True)
def isolated_handlers():
    original = dict(kafka_io._handlers)
    kafka_io._handlers.clear()
    yield
    kafka_io._handlers.clear()
    kafka_io._handlers.update(original)


class FakeConsumer:
    instances = []

    def __init__(self, *topics, **kwargs):
        self.topics = topics
        self.kwargs = kwargs
        self.queue = asyncio.Queue()
        self.commits = []
        self.stopped = False
        FakeConsumer.instances.append(self)

    async def start(self):
        return None

    def __aiter__(self):
        return self

    async def __anext__(self):
        return await self.queue.get()

    async def commit(self, offsets):
        self.commits.append(offsets)

    async def stop(self):
        self.stopped = True


@pytest.mark.asyncio
async def test_topics_use_independent_consumers_and_long_handler_does_not_block(monkeypatch):
    slow_started = asyncio.Event()
    slow_release = asyncio.Event()
    fast_done = asyncio.Event()
    FakeConsumer.instances = []

    async def slow_handler(_payload):
        slow_started.set()
        await slow_release.wait()

    async def fast_handler(_payload):
        fast_done.set()

    def fake_factory(*topics, **kwargs):
        consumer = FakeConsumer(*topics, **kwargs)
        consumer.queue.put_nowait(SimpleNamespace(
            topic=topics[0],
            partition=0,
            offset=0,
            key=b"user-1",
            value=b'{"id": 1}',
        ))
        return consumer

    monkeypatch.setattr(kafka_io, "AIOKafkaConsumer", fake_factory)
    monkeypatch.setattr(kafka_io, "settings", settings.model_copy(update={
        "kafka_max_poll_interval_ms": 600_000,
    }))
    kafka_io.register("ai.report.generate", slow_handler)
    kafka_io.register("ai.quiz.evaluate", fast_handler)

    manager = asyncio.create_task(kafka_io.consume_loop())
    try:
        await asyncio.wait_for(
            asyncio.gather(slow_started.wait(), fast_done.wait()),
            timeout=2,
        )
        assert fast_done.is_set()
        assert len(FakeConsumer.instances) == 2
        assert {
            consumer.topics[0] for consumer in FakeConsumer.instances
        } == {"ai.report.generate", "ai.quiz.evaluate"}
        assert all(len(consumer.topics) == 1 for consumer in FakeConsumer.instances)
        assert all(
            consumer.kwargs["max_poll_interval_ms"] == 600_000
            for consumer in FakeConsumer.instances
        )
    finally:
        slow_release.set()
        manager.cancel()
        with pytest.raises(asyncio.CancelledError):
            await manager


@pytest.mark.asyncio
async def test_handler_is_retried_before_ack(monkeypatch):
    calls = 0
    dlq = []

    async def handler(_payload):
        nonlocal calls
        calls += 1
        if calls == 1:
            raise RuntimeError("temporary database failure")

    async def capture_dlq(topic, payload, *, key=None):
        dlq.append((topic, payload, key))

    monkeypatch.setattr(kafka_io, "settings", settings.model_copy(update={
        "kafka_consumer_max_attempts": 3,
        "kafka_retry_backoff_seconds": 0,
    }))
    monkeypatch.setattr(kafka_io, "send_json", capture_dlq)
    kafka_io.register("topic.a", handler)

    await kafka_io._process_message("topic.a", b'{"id": 1}')

    assert calls == 2
    assert dlq == []


@pytest.mark.asyncio
async def test_exhausted_handler_is_published_to_dlq(monkeypatch):
    calls = 0
    dlq = []

    async def handler(_payload):
        nonlocal calls
        calls += 1
        raise RuntimeError("database still unavailable")

    async def capture_dlq(topic, payload, *, key=None):
        dlq.append((topic, payload, key))

    monkeypatch.setattr(kafka_io, "settings", settings.model_copy(update={
        "kafka_consumer_max_attempts": 3,
        "kafka_retry_backoff_seconds": 0,
    }))
    monkeypatch.setattr(kafka_io, "send_json", capture_dlq)
    kafka_io.register("topic.a", handler)

    await kafka_io._process_message(
        "topic.a", b'{"id": 1}', record={"partition": 2, "offset": 42, "key": "u1"})

    assert calls == 3
    assert len(dlq) == 1
    topic, envelope, key = dlq[0]
    assert topic == "topic.a.dlq"
    assert key == "u1"
    assert envelope["originalPartition"] == 2
    assert envelope["originalOffset"] == 42
    assert envelope["payload"] == {"id": 1}
    assert envelope["attempts"] == 3
    assert envelope["errorType"] == "RuntimeError"


@pytest.mark.asyncio
async def test_poison_payload_is_preserved_in_dlq(monkeypatch):
    dlq = []

    async def capture_dlq(topic, payload, *, key=None):
        dlq.append((topic, payload, key))

    monkeypatch.setattr(kafka_io, "send_json", capture_dlq)

    await kafka_io._process_message("topic.a", b"not-json")

    assert len(dlq) == 1
    topic, envelope, _ = dlq[0]
    assert topic == "topic.a.dlq"
    assert envelope["rawPayload"] == "not-json"
    assert envelope["payload"] is None
    assert envelope["errorType"] == "JSONDecodeError"
    # 确保 envelope 可序列化，真实发送不会再因字段类型失败。
    json.dumps(envelope)
