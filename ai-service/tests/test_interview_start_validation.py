"""面试启动载荷与当前单编程题图能力的契约测试。"""
from types import SimpleNamespace

import pytest
from fastapi import HTTPException

from app.interview import api
from app.interview.api import InterviewStartValidationError, _build_initial_state
from app.schemas import StartRequest


def _start_request(*, interview_type="technical", coding_enabled=True,
                   questions=None, projects=None) -> StartRequest:
    return StartRequest.model_validate({
        "sessionId": 1,
        "userId": 1,
        "positionType": "backend",
        "interviewType": interview_type,
        "difficulty": 2,
        "questionCount": len(questions or []),
        "config": {"codingEnabled": coding_enabled, "followupMax": 2},
        "resumeContext": {"projects": projects or []},
        "preselectedQuestions": questions or [],
    })


def _bagu(question_id: int = 1) -> dict:
    return {
        "questionId": question_id,
        "type": 2,
        "title": f"八股题 {question_id}",
        "keyPoints": "要点",
    }


def _coding(question_id: int = 2, question_type=3) -> dict:
    return {
        "questionId": question_id,
        "type": question_type,
        "title": f"编程题 {question_id}",
    }


def test_project_interview_without_highlights_is_rejected():
    request = _start_request(
        interview_type="project",
        coding_enabled=False,
        questions=[_bagu()],
        projects=[{"name": "项目 A", "highlights": []}],
    )

    with pytest.raises(InterviewStartValidationError, match="没有亮点|未解析出项目亮点"):
        _build_initial_state(request, "project-empty")


@pytest.mark.asyncio
async def test_project_interview_without_highlights_maps_to_http_400(monkeypatch):
    class EmptyGraph:
        async def aget_state(self, config):
            return SimpleNamespace(values={}, next=())

    async def fake_get_graph():
        return EmptyGraph()

    monkeypatch.setattr(api, "get_graph", fake_get_graph)
    request = _start_request(
        interview_type="project",
        coding_enabled=False,
        questions=[_bagu()],
        projects=[],
    )

    with pytest.raises(HTTPException) as exc_info:
        await api.interview_start(
            request,
            x_user_id=1,
            x_ai_provider="",
            x_ai_key="",
            x_ai_model="",
            x_ai_base_url="",
            x_ai_key_id=None,
        )

    assert exc_info.value.status_code == 400


def test_project_interview_uses_resume_highlights_only():
    request = _start_request(
        interview_type="project",
        coding_enabled=False,
        questions=[_bagu()],
        projects=[{"name": "项目 A", "highlights": ["实现缓存一致性"]}],
    )

    state = _build_initial_state(request, "project-ready")

    assert state["question_queue"] == [{
        "questionId": None,
        "title": "实现缓存一致性",
        "type": "project",
        "projectName": "项目 A",
    }]


@pytest.mark.parametrize("question_type", [3, "3", "coding"])
def test_single_coding_question_at_end_is_recognized(question_type):
    request = _start_request(questions=[_bagu(), _coding(question_type=question_type)])

    state = _build_initial_state(request, "coding-last")

    assert state["question_queue"] == [_bagu()]
    assert state["coding_question"]["questionId"] == 2


def test_multiple_coding_questions_are_rejected():
    request = _start_request(
        questions=[_bagu(), _coding(2), _coding(3)],
    )

    with pytest.raises(InterviewStartValidationError, match="最多支持一道编程题"):
        _build_initial_state(request, "coding-multiple")


def test_coding_question_before_last_question_is_rejected():
    request = _start_request(
        questions=[_coding(2), _bagu(1)],
    )

    with pytest.raises(InterviewStartValidationError, match="位于.*末尾"):
        _build_initial_state(request, "coding-order")


def test_coding_question_with_coding_disabled_is_rejected():
    request = _start_request(
        coding_enabled=False,
        questions=[_bagu(), _coding(2)],
    )

    with pytest.raises(InterviewStartValidationError, match="codingEnabled=false"):
        _build_initial_state(request, "coding-disabled")
