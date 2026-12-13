"""面试编排 HTTP 请求。"""
from typing import Literal

from pydantic import ConfigDict, Field, model_validator

from app.schemas.common import ContractModel


class StartConfig(ContractModel):
    coding_enabled: bool = Field(default=True, alias="codingEnabled")
    followup_max: int = Field(default=2, alias="followupMax", ge=0, le=5)


class InterviewSampleCase(ContractModel):
    input: str = Field(max_length=20_000)
    expected_output: str = Field(alias="expectedOutput", max_length=20_000)


class InterviewQuestion(ContractModel):
    """Java 组卷结果；保留 extra 以兼容后续新增题目富字段。"""

    model_config = ConfigDict(
        populate_by_name=True,
        extra="allow",
    )

    question_id: int = Field(alias="questionId", gt=0)
    title: str = Field(min_length=1, max_length=500)
    type: int | str | None = None
    kp_id: int | str | None = Field(default=None, alias="kpId")
    key_points: str | None = Field(default=None, alias="keyPoints", max_length=20_000)
    content: str | None = Field(default=None, max_length=64_000)
    difficulty: int | None = Field(default=None, ge=1, le=3)
    position_type: str | None = Field(default=None, alias="positionType", max_length=32)
    language: str | None = Field(default=None, max_length=16)
    languages: list[str] | None = Field(default=None, max_length=8)
    time_limit_ms: int | None = Field(default=None, alias="timeLimitMs", gt=0)
    memory_limit_kb: int | None = Field(default=None, alias="memoryLimitKb", gt=0)
    sample_cases: list[InterviewSampleCase] | None = Field(default=None, alias="sampleCases")


class StartRequest(ContractModel):
    """启动面试；sessionId/userId 与 Java 会话保持一致。"""

    session_id: int = Field(alias="sessionId", gt=0)
    user_id: int = Field(alias="userId", gt=0)
    position_type: Literal[
        "backend",
        "frontend",
        "algorithm",
        "test_ops",
        "common",
    ] = Field(default="backend", alias="positionType")
    interview_type: Literal[
        "technical",
        "bagu",
        "project",
        "hr",
    ] = Field(default="technical", alias="interviewType")
    resume_context: dict | None = Field(default=None, alias="resumeContext")
    difficulty: int = Field(default=2, ge=1, le=3)
    question_count: int = Field(default=5, alias="questionCount", ge=1, le=10)
    config: StartConfig = Field(default_factory=StartConfig)
    preselected_questions: list[InterviewQuestion] = Field(
        default_factory=list,
        alias="preselectedQuestions",
        max_length=10,
    )


class MessageRequest(ContractModel):
    """面试用户发言。"""

    content: str = Field(min_length=1, max_length=4_000)
    request_id: str = Field(default="", alias="requestId", max_length=64)


class FailedCasePayload(ContractModel):
    model_config = ConfigDict(
        populate_by_name=True,
        extra="allow",
    )

    case_index: int | None = Field(default=None, alias="caseIndex", ge=0)
    is_sample: bool | None = Field(default=None, alias="isSample")
    input: str | None = Field(default=None, max_length=20_000)
    expected: str | None = Field(default=None, max_length=20_000)
    actual: str | None = Field(default=None, max_length=20_000)


class JudgeResultPayload(ContractModel):
    """判题结果富字段；extra 保留 code/language 等附加信息。"""

    model_config = ConfigDict(
        populate_by_name=True,
        extra="allow",
    )

    result: str | None = Field(default=None, max_length=16)
    passed_cases: int | None = Field(default=None, alias="passedCases", ge=0)
    total_cases: int | None = Field(default=None, alias="totalCases", ge=0)
    time_ms: int | None = Field(default=None, alias="timeMs", ge=0)
    memory_kb: int | None = Field(default=None, alias="memoryKb", ge=0)
    error: str | None = Field(default=None, max_length=64_000)
    failed_case: FailedCasePayload | None = Field(default=None, alias="failedCase")
    code: str | None = Field(default=None, max_length=65_535)
    language: str | None = Field(default=None, max_length=16)


class CodeResultRequest(ContractModel):
    """判题结果回填或主动跳过/结束。"""

    action: Literal["submit", "skip", "end"]
    judge_result: JudgeResultPayload | None = Field(default=None, alias="judgeResult")

    @model_validator(mode="after")
    def validate_submit_payload(self):
        if self.action == "submit" and self.judge_result is None:
            raise ValueError("action=submit 时必须提供 judgeResult")
        return self
