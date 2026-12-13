"""ai-service 应用配置。

本地开发从 ai-service/.env 读取配置；容器和生产环境通过环境变量覆盖。
所有业务模块统一导入 settings，避免散落的 os.environ.get 和字符串类型转换。
"""
from pathlib import Path

from pydantic import Field, ValidationError
from pydantic_settings import BaseSettings, SettingsConfigDict

_ENV_FILE = Path(__file__).resolve().parent.parent / ".env"


class Settings(BaseSettings):
    """类型化配置；必填项缺失时在服务启动阶段直接失败。"""

    model_config = SettingsConfigDict(
        env_file=_ENV_FILE,
        env_file_encoding="utf-8",
        case_sensitive=False,
        extra="ignore",
        frozen=True,
    )

    # 服务间共享密钥（与 Java 侧 INTERNAL_TOKEN 同名同值）
    internal_token: str = Field(min_length=1)

    # Kafka
    kafka_addr: str = Field(min_length=1)
    kafka_consumer_enabled: bool = True
    kafka_consumer_max_attempts: int = Field(default=3, ge=1)
    kafka_retry_backoff_seconds: float = Field(default=1.0, ge=0)
    kafka_dlq_suffix: str = ".dlq"
    kafka_max_poll_interval_ms: int = Field(default=600_000, ge=1_000)

    # interview-app（BYOK 解析、Token 用量和报告回调）
    user_service_url: str = "http://127.0.0.1:8081"
    interview_service_url: str = "http://127.0.0.1:8081"

    # LLM
    llm_timeout_seconds: int = Field(default=60, gt=0)

    # Redis：LangGraph 面试官 Agent 的 Checkpointer 存储，必须使用 db 0
    redis_url: str = Field(min_length=1)
    interview_checkpoint_ttl_days: int = Field(default=30, ge=1)
    sse_ping_seconds: float = Field(default=15, gt=0)
    sse_queue_maxsize: int = Field(default=256, ge=1)

    # Kafka topic（与 interview-app 的 KafkaTopicConfig 保持一致）
    topic_quiz_evaluate: str = "ai.quiz.evaluate"
    topic_quiz_result: str = "ai.quiz.result"
    topic_report_generate: str = "ai.report.generate"
    topic_resume_parse: str = "ai.resume.parse"


try:
    settings = Settings()
except ValidationError as exc:
    raise RuntimeError(
        "ai-service 配置缺失或格式错误。请复制 ai-service/.env.example 为 "
        "ai-service/.env，或通过环境变量注入；详细错误如下：\n"
        f"{exc}"
    ) from exc
