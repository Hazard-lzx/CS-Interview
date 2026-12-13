"""刷题相关 HTTP 请求。"""
from pydantic import Field

from app.schemas.common import ContractModel


class QuizEvaluateRequest(ContractModel):
    """简答评分 HTTP 调试通道（正式链路仍走 Kafka）。"""

    user_id: int = Field(alias="userId", gt=0)
    question_title: str = Field(alias="questionTitle", min_length=1, max_length=500)
    reference_answer: str = Field(alias="referenceAnswer", min_length=1, max_length=20_000)
    user_answer: str = Field(alias="userAnswer", max_length=8_000)
