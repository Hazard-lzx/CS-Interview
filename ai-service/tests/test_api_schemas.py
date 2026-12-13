"""内部 API 请求契约：别名、枚举和数值边界。"""
import pytest
from pydantic import ValidationError

from app.schemas import (
    ChatStreamRequest,
    CodeResultRequest,
    KeyTestRequest,
    PlanGenerateRequest,
    StartRequest,
)


def test_key_test_request_masks_secret():
    request = KeyTestRequest.model_validate({
        "provider": "deepseek",
        "apiKey": "sk-test-secret",
        "baseUrl": "https://api.deepseek.com",
        "modelName": "deepseek-chat",
    })

    assert request.api_key.get_secret_value() == "sk-test-secret"
    assert "sk-test-secret" not in repr(request)


def test_chat_stream_rejects_invalid_role_and_temperature():
    with pytest.raises(ValidationError):
        ChatStreamRequest.model_validate({
            "messages": [{"role": "tool", "content": "hello"}],
        })

    with pytest.raises(ValidationError):
        ChatStreamRequest.model_validate({
            "messages": [{"role": "user", "content": "hello"}],
            "temperature": 2.1,
        })


def test_start_request_validates_contract_and_preserves_aliases():
    request = StartRequest.model_validate({
        "sessionId": 1,
        "userId": 2,
        "positionType": "backend",
        "interviewType": "technical",
        "difficulty": 2,
        "questionCount": 2,
        "config": {"codingEnabled": True, "followupMax": 2},
        "preselectedQuestions": [{
            "questionId": 31,
            "title": "MySQL 索引",
            "kpId": 21,
            "keyPoints": "B+树;回表",
        }],
    })

    assert request.preselected_questions[0].question_id == 31
    assert request.preselected_questions[0].model_dump(
        by_alias=True,
        exclude_none=True,
    )["questionId"] == 31

    with pytest.raises(ValidationError):
        StartRequest.model_validate({
            "sessionId": 1,
            "userId": 2,
            "positionType": "mobile",
        })

    with pytest.raises(ValidationError):
        StartRequest.model_validate({
            "sessionId": 1,
            "userId": 2,
            "questionCount": 11,
        })


def test_code_result_submit_requires_judge_payload():
    with pytest.raises(ValidationError):
        CodeResultRequest.model_validate({"action": "submit"})

    request = CodeResultRequest.model_validate({
        "action": "submit",
        "judgeResult": {
            "result": "AC",
            "passedCases": 3,
            "totalCases": 3,
            "code": "print(1)",
            "language": "python3",
        },
    })

    payload = request.judge_result.model_dump(by_alias=True, exclude_none=True)
    assert payload["passedCases"] == 3
    assert payload["code"] == "print(1)"


def test_plan_request_validates_aliases_and_ranges():
    request = PlanGenerateRequest.model_validate({
        "userId": 7,
        "targetPosition": "backend",
        "weeks": 4,
        "profile": {"selfLevel": 3, "correctRate": 0.72},
        "weakPoints": [{"kpId": 21, "kpName": "MySQL", "mastery": 0.4}],
        "recentPlans": ["第一周计划"],
    })

    assert request.user_id == 7
    assert request.profile.self_level == 3
    assert request.weak_points[0].kp_id == 21

    with pytest.raises(ValidationError):
        PlanGenerateRequest.model_validate({"userId": 7, "weeks": 13})
