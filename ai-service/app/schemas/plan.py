"""周计划生成请求。"""
from pydantic import Field

from app.schemas.common import ContractModel


class WeakPoint(ContractModel):
    kp_id: int = Field(alias="kpId", gt=0)
    kp_name: str = Field(default="", alias="kpName", max_length=128)
    mastery: float = Field(default=0.5, ge=0, le=1)


class PlanProfile(ContractModel):
    self_level: int = Field(default=2, alias="selfLevel", ge=1, le=5)
    quiz_days: int | None = Field(default=None, alias="quizDays", ge=0)
    correct_rate: float | None = Field(default=None, alias="correctRate", ge=0, le=1)


class PlanGenerateRequest(ContractModel):
    """请求体 + userId（BYOK resolve 用）。"""

    user_id: int = Field(alias="userId", gt=0)
    target_position: str = Field(default="backend", alias="targetPosition", min_length=1, max_length=32)
    deadline: str | None = Field(default=None, max_length=32)
    weeks: int = Field(default=4, ge=1, le=12)
    profile: PlanProfile = Field(default_factory=PlanProfile)
    weak_points: list[WeakPoint] = Field(
        default_factory=list,
        alias="weakPoints",
        max_length=100,
    )
    recent_plans: list[str] = Field(
        default_factory=list,
        alias="recentPlans",
        max_length=20,
    )
