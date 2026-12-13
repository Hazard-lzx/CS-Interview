"""Java 面试预组卷载荷到提问 Prompt 的契约测试。"""
from types import SimpleNamespace

import pytest

from app.interview import context, prompts
from app.interview.api import _build_initial_state
from app.interview.nodes import bagu_ask, critique_code
from app.schemas import StartRequest


JAVA_START_PAYLOAD = {
    "sessionId": 1,
    "userId": 1,
    "positionType": "backend",
    "interviewType": "technical",
    "difficulty": 2,
    "questionCount": 2,
    "config": {"codingEnabled": True, "followupMax": 2},
    "preselectedQuestions": [
        {
            "questionId": 31,
            "type": 2,
            "title": "讲讲 MySQL 索引",
            "kpId": 21,
            "keyPoints": "B+树;聚簇索引;回表",
        },
        {
            "questionId": 101,
            "type": 3,
            "title": "两数之和",
            "kpId": 5,
            "keyPoints": "数组;哈希表",
            "content": "给定数组和目标值，返回两数下标",
        },
    ],
}


class CapturingInterviewer:
    def __init__(self):
        self.messages = []

    async def astream(self, messages):
        self.messages = messages
        yield SimpleNamespace(content="已处理")


class StubCritique:
    async def ainvoke(self, messages):
        return {"score": 9.0, "weakness_tags": []}


@pytest.mark.asyncio
async def test_java_preselected_payload_reaches_bagu_and_code_prompts():
    request = StartRequest.model_validate(JAVA_START_PAYLOAD)
    state = _build_initial_state(request, "java-contract")
    interviewer = CapturingInterviewer()

    def factory(kind, schema=None):
        return interviewer if kind == "interviewer" else StubCritique()

    context.set_llm_factory(factory)
    try:
        await bagu_ask(state)
        bagu_prompt = interviewer.messages[-1].content
        assert "B+树;聚簇索引;回表" in bagu_prompt
        assert "（未关联知识点）" not in bagu_prompt

        await critique_code({
            **state,
            "judge_result": {
                "result": "AC",
                "passedCases": 10,
                "totalCases": 10,
                "language": "java",
                "code": "class Solution {}",
            },
        })
        code_prompt = interviewer.messages[-1].content
        assert "数组;哈希表" in code_prompt
        assert "（未关联知识点）" not in code_prompt
    finally:
        context.set_llm_factory(None)


def test_question_knowledge_points_accepts_legacy_kp_names_list():
    assert prompts.question_knowledge_points({"kpNames": ["B+树", "回表"]}) == "B+树、回表"
    assert prompts.question_knowledge_points({
        "keyPoints": "聚簇索引",
        "kpNames": ["不应覆盖", "主契约"],
    }) == "聚簇索引"
