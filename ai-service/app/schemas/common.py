"""Schema 公共基类与共享契约类型。"""
from typing import TypedDict

from pydantic import BaseModel, ConfigDict


class ContractModel(BaseModel):
    """所有内部 HTTP 契约的统一配置：接受字段名，也接受 Java 侧 camelCase 别名。"""

    model_config = ConfigDict(
        populate_by_name=True,
        extra="ignore",
    )


class ByokKey(TypedDict):
    """请求级 BYOK 四要素；只存在于内存上下文，不进入 checkpoint。"""

    keyId: int | None
    provider: str
    apiKey: str
    baseUrl: str
    modelName: str
