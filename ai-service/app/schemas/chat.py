"""Key 连通性测试与通用聊天请求。"""
from typing import Literal

from pydantic import Field, SecretStr, field_validator

from app.schemas.common import ContractModel


class KeyTestRequest(ContractModel):
    """BYOK 四要素；API Key 使用 SecretStr，避免 repr 或校验错误泄露明文。"""

    provider: str = Field(min_length=1, max_length=32)
    api_key: SecretStr = Field(alias="apiKey")
    base_url: str = Field(alias="baseUrl", max_length=512)
    model_name: str = Field(alias="modelName", min_length=1, max_length=128)

    @field_validator("api_key")
    @classmethod
    def validate_api_key(cls, value: SecretStr) -> SecretStr:
        if len(value.get_secret_value()) < 8:
            raise ValueError("apiKey 长度不能少于 8")
        return value


class ChatMessage(ContractModel):
    role: Literal["system", "user", "assistant"]
    content: str = Field(max_length=64_000)


class ChatStreamRequest(ContractModel):
    """通用流式补全请求。"""

    messages: list[ChatMessage] = Field(min_length=1, max_length=100)
    temperature: float = Field(default=0.7, ge=0, le=2)
    max_tokens: int | None = Field(
        default=None,
        alias="maxTokens",
        ge=1,
        le=32_768,
    )
