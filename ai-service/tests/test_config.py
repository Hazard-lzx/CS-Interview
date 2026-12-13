"""配置加载约定：必填校验、类型转换和环境变量优先级。"""
import pytest
from pydantic import ValidationError

from app.config import Settings


def test_required_settings_are_validated(monkeypatch):
    monkeypatch.delenv("INTERNAL_TOKEN", raising=False)
    monkeypatch.delenv("REDIS_URL", raising=False)

    with pytest.raises(ValidationError) as exc_info:
        Settings(_env_file=None)

    fields = {error["loc"][0] for error in exc_info.value.errors()}
    assert fields == {"internal_token", "redis_url", "kafka_addr"}


def test_environment_variables_override_dotenv(monkeypatch):
    monkeypatch.setenv("KAFKA_ADDR", "override-broker:9092")

    loaded = Settings()

    assert loaded.kafka_addr == "override-broker:9092"


def test_invalid_numeric_setting_is_rejected(monkeypatch):
    monkeypatch.setenv("KAFKA_CONSUMER_MAX_ATTEMPTS", "0")

    with pytest.raises(ValidationError):
        Settings()
