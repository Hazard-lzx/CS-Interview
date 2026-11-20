"""Kafka 通用消费与回发框架（M5）

框架职责（业务无关）：
- handler 注册表：register(topic, handler)，业务模块启动时注册，框架按 topic 分发
- 消费组 ai-service：多 topic 订阅、逐条处理、成功后手动提交位移
- broker 不可达不阻塞服务启动：producer 启动 / 消费连接均为后台退避重试
- 毒丸消息（JSON 解析失败）记日志跳过；handler 内部异常兜底记日志，不重投不死循环
- send_and_wait 无限重试（结果绝不能丢，消费侧按业务 id 幂等落库）
"""
import asyncio
import json
import logging
from collections.abc import Awaitable, Callable

from aiokafka import AIOKafkaConsumer, AIOKafkaProducer

from app import settings

logger = logging.getLogger("ai-service.kafka")

# topic -> handler（payload 已解析为 dict；handler 内部自行处理业务失败并回发结果）
Handler = Callable[[dict], Awaitable[None]]
_handlers: dict[str, Handler] = {}

_producer: AIOKafkaProducer | None = None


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
            if _producer is None:
                _producer = AIOKafkaProducer(bootstrap_servers=settings.KAFKA_ADDR)
                await _producer.start()
                logger.info("kafka producer started, brokers=%s", settings.KAFKA_ADDR)
            return
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            _producer = None
            logger.warning("kafka producer start failed, retry in 10s", exc_info=True)
            await asyncio.sleep(10)


async def stop_producer() -> None:
    global _producer
    if _producer is not None:
        try:
            await _producer.stop()
        except Exception:  # noqa: BLE001
            pass
        _producer = None
        logger.info("kafka producer stopped")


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
                await _dispatch(msg.topic, msg.value)
                await consumer.commit()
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
    """框架级分发：JSON 解析 + 异常兜底；业务失败语义（如回发 error 结果）由 handler 自行处理"""
    try:
        payload = json.loads(raw)
    except (json.JSONDecodeError, UnicodeDecodeError):
        logger.error("invalid kafka payload, topic=%s skip: %r", topic, raw)
        return
    handler = _handlers.get(topic)
    if handler is None:
        logger.warning("no handler for topic=%s, skip", topic)
        return
    try:
        await handler(payload)
    except asyncio.CancelledError:
        raise
    except Exception:  # noqa: BLE001 - handler 兜底：单条失败不影响消费组
        logger.exception("kafka handler error, topic=%s", topic)


async def send_json(topic: str, payload: dict, *, key: str | None = None) -> None:
    """JSON 回发（key 保证同分区有序）；无限重试防结果丢失"""
    while True:
        try:
            if _producer is None:
                await ensure_producer_loop()
            await _producer.send_and_wait(
                topic,
                key=(key or "").encode(),
                value=json.dumps(payload, ensure_ascii=False).encode(),
            )
            return
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001 - 发送级失败：退避重试
            logger.warning("kafka send failed, retry in 10s, topic=%s", topic, exc_info=True)
            await asyncio.sleep(10)
