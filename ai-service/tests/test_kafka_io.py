"""Kafka 消费可靠性：重试、DLQ 与 handler 异常不再被静默吞掉。"""
import json

import pytest

from app import kafka_io, settings


@pytest.fixture(autouse=True)
def isolated_handlers():
    original = dict(kafka_io._handlers)
    kafka_io._handlers.clear()
    yield
    kafka_io._handlers.clear()
    kafka_io._handlers.update(original)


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

    monkeypatch.setattr(settings, "KAFKA_CONSUMER_MAX_ATTEMPTS", 3)
    monkeypatch.setattr(settings, "KAFKA_RETRY_BACKOFF_SECONDS", 0)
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

    monkeypatch.setattr(settings, "KAFKA_CONSUMER_MAX_ATTEMPTS", 3)
    monkeypatch.setattr(settings, "KAFKA_RETRY_BACKOFF_SECONDS", 0)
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
