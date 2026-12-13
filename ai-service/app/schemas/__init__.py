"""HTTP 请求契约。"""

from app.schemas.chat import ChatMessage, ChatStreamRequest, KeyTestRequest
from app.schemas.interview import (
    CodeResultRequest,
    InterviewQuestion,
    JudgeResultPayload,
    MessageRequest,
    StartConfig,
    StartRequest,
)
from app.schemas.quiz import QuizEvaluateRequest
from app.schemas.plan import PlanGenerateRequest, PlanProfile, WeakPoint

__all__ = [
    "ChatMessage",
    "ChatStreamRequest",
    "CodeResultRequest",
    "InterviewQuestion",
    "JudgeResultPayload",
    "KeyTestRequest",
    "MessageRequest",
    "PlanGenerateRequest",
    "PlanProfile",
    "QuizEvaluateRequest",
    "StartConfig",
    "StartRequest",
    "WeakPoint",
]
