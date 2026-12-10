"""Kafka 通用消费与回发框架

框架职责（业务无关）：
- handler 注册表：register(topic, handler)，业务模块启动时注册，框架按 topic 分发
- 消费组 ai-service：多 topic 订阅、逐条处理、成功后手动提交位移
- broker 不可达不阻塞服务启动：producer 启动 / 消费连接均为后台退避重试
- handler 异常指数退避重试；耗尽后投递 DLQ，DLQ 成功后才提交 offset
- 毒丸消息直接投递 DLQ；不再出现“记日志后正常返回并提交 offset”
- send_and_wait 无限重试（结果绝不能丢，消费侧按业务 id 幂等落库）
"""
import asyncio
import json
import logging
from collections.abc import Awaitable, Callable
from datetime import datetime, timezone

from aiokafka import AIOKafkaConsumer, AIOKafkaProducer
from aiokafka.structs import TopicPartition

from app import settings

logger = logging.getLogger("ai-service.kafka")

# topic -> handler（payload 已解析为 dict；handler 内部自行处理业务失败并回发结果）
Handler = Callable[[dict], Awaitable[None]]
_handlers: dict[str, Handler] = {}

_producer: AIOKafkaProducer | None = None
_producer_lock = asyncio.Lock()


def register(topic: str, handler: Handler) -> None:
    """注册 topic 处理器（业务模块 import 时调用；重复注册以最后一次为准）"""
    _handlers[topic] = handler
    logger.info("kafka handler registered, topic=%s", topic)


def topics() -> list[str]:
    return list(_handlers)


async def ensure_producer_loop() -> None:
    """后台保活 producer：启动失败退避重试，断连后由 send_json 内部重建兜底"""
    global _producer
    while True:
        try:
            async with _producer_lock:
                if _producer is None:
                    _producer = AIOKafkaProducer(bootstrap_servers=settings.KAFKA_ADDR)
                    await _producer.start()
                    logger.info("kafka producer started, brokers=%s", settings.KAFKA_ADDR)
            return
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            async with _producer_lock:
                _producer = None
            logger.warning("kafka producer start failed, retry in 10s", exc_info=True)
            await asyncio.sleep(10)


async def stop_producer() -> None:
    global _producer
    async with _producer_lock:
        producer, _producer = _producer, None
    if producer is not None:
        try:
            await producer.stop()
        except Exception:  # noqa: BLE001
            pass
        logger.info("kafka producer stopped")


async def _drop_producer() -> None:
    """发送失败后丢弃旧连接，下一轮 send_json 会重建 producer。"""
    global _producer
    async with _producer_lock:
        producer, _producer = _producer, None
    if producer is not None:
        try:
            await producer.stop()
        except Exception:  # noqa: BLE001
            pass


async def consume_loop() -> None:
    """消费所有已注册 topic；broker 不可达时退避重连（服务启动顺序无关）"""
    while True:
        if not _handlers:
            logger.info("no kafka handler registered, consumer idle")
            await asyncio.sleep(30)
            continue
        consumer = AIOKafkaConsumer(
            *_handlers.keys(),
            bootstrap_servers=settings.KAFKA_ADDR,
            group_id="ai-service",
            auto_offset_reset="earliest",
            enable_auto_commit=False,
        )
        try:
            await consumer.start()
            logger.info("kafka consumer started, topics=%s", list(_handlers.keys()))
            async for msg in consumer:
                key = msg.key.decode("utf-8", errors="replace") if isinstance(msg.key, bytes) else msg.key
                await _process_message(
                    msg.topic,
                    msg.value,
                    record={
                        "partition": msg.partition,
                        "offset": msg.offset,
                        "key": key,
                    },
                )
                # 只提交当前消息所在分区，避免 commit() 顺带提交其他分区的预取位置。
                tp = TopicPartition(msg.topic, msg.partition)
                await consumer.commit({tp: msg.offset + 1})
        except asyncio.CancelledError:
            logger.info("kafka consumer cancelled")
            await consumer.stop()
            return
        except Exception:  # noqa: BLE001 - 连接级故障：退避重连
            logger.exception("kafka consumer error, retry in 10s")
            await asyncio.sleep(10)
        finally:
            try:
                await consumer.stop()
            except Exception:  # noqa: BLE001
                pass


async def _dispatch(topic: str, raw: bytes | str) -> None:
    """兼容入口：按完整重试/DLQ 语义处理单条消息。"""
    await _process_message(topic, raw)


async def _process_message(
    topic: str,
    raw: bytes | str,
    *,
    record: dict | None = None,
) -> None:
    """处理单条消息；返回时保证业务成功或原消息已进入 DLQ。"""
    raw_text = raw.decode("utf-8", errors="replace") if isinstance(raw, bytes) else raw
    try:
        payload = json.loads(raw_text)
    except (json.JSONDecodeError, UnicodeDecodeError, TypeError) as exc:
        await _publish_dlq(topic, raw_text, payload=None, exc=exc, attempts=0, record=record)
        return
    if not isinstance(payload, dict):
        await _publish_dlq(
            topic,
            raw_text,
            payload=payload,
            exc=ValueError("Kafka payload must be a JSON object"),
            attempts=0,
            record=record,
        )
        return

    handler = _handlers.get(topic)
    if handler is None:
        await _publish_dlq(
            topic,
            raw_text,
            payload=payload,
            exc=LookupError(f"no handler registered for topic={topic}"),
            attempts=0,
            record=record,
        )
        return

    attempts = settings.KAFKA_CONSUMER_MAX_ATTEMPTS
    last_exc: Exception | None = None
    for attempt in range(1, attempts + 1):
        try:
            await handler(payload)
            return
        except asyncio.CancelledError:
            raise
        except Exception as exc:  # noqa: BLE001 - 短暂故障需要重试
            last_exc = exc
            if attempt >= attempts:
                break
            delay = settings.KAFKA_RETRY_BACKOFF_SECONDS * (2 ** (attempt - 1))
            logger.warning(
                "kafka handler failed, retry %d/%d in %.1fs, topic=%s",
                attempt, attempts, delay, topic, exc_info=True,
            )
            if delay > 0:
                await asyncio.sleep(delay)

    assert last_exc is not None
    await _publish_dlq(
        topic,
        raw_text,
        payload=payload,
        exc=last_exc,
        attempts=attempts,
        record=record,
    )


async def _publish_dlq(
    topic: str,
    raw_text: str,
    *,
    payload: object | None,
    exc: Exception,
    attempts: int,
    record: dict | None,
) -> None:
    """投递失败会由 send_json 持续重试，因此原 offset 绝不会被提前提交。"""
    dlq_topic = f"{topic}{settings.KAFKA_DLQ_SUFFIX}"
    envelope = {
        "originalTopic": topic,
        "originalPartition": (record or {}).get("partition"),
        "originalOffset": (record or {}).get("offset"),
        "originalKey": (record or {}).get("key"),
        "payload": payload,
        "rawPayload": raw_text if payload is None else None,
        "errorType": type(exc).__name__,
        "errorMessage": str(exc)[:1000],
        "attempts": attempts,
        "failedAt": datetime.now(timezone.utc).isoformat(),
    }
    logger.error(
        "publishing kafka message to dlq, topic=%s dlq=%s attempts=%d error=%s",
        topic, dlq_topic, attempts, exc,
    )
    await send_json(
        dlq_topic,
        envelope,
        key=(record or {}).get("key") or f"{topic}:{record or {}}",
    )


async def _send_json_once(topic: str, payload: dict, key: str | None) -> None:
    if _producer is None:
        await ensure_producer_loop()
    if _producer is None:
        raise RuntimeError("kafka producer is not ready")
    await _producer.send_and_wait(
        topic,
        key=(key or "").encode(),
        value=json.dumps(payload, ensure_ascii=False).encode(),
    )


async def send_json(topic: str, payload: dict, *, key: str | None = None) -> None:
    """JSON 回发（key 保证同分区有序）；无限重试防结果丢失"""
    while True:
        try:
            await _send_json_once(topic, payload, key)
            return
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001 - 发送级失败：退避重试
            await _drop_producer()
            logger.warning("kafka send failed, retry in 10s, topic=%s", topic, exc_info=True)
            await asyncio.sleep(10)
