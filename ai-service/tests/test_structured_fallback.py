"""评分结构化输出的安全 JSON 修复测试。"""
import pytest
from langchain_core.exceptions import OutputParserException

from app.interview import context, prompts
from app.interview.nodes import SCORING_OUTPUT_CONTRACT, _critique, _repair_structured_output
from app.interview.state import CodingScore, Critique, SelfIntroCritique
from app.prompt_safety import UNTRUSTED_DATA_GUARD


class CapturingStructuredModel:
    def __init__(self):
        self.messages = None

    async def ainvoke(self, messages):
        self.messages = messages
        return {"score": 7.0}


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("schema", "system_prompt"),
    [
        (Critique, prompts.P3_CRITIQUE_SYSTEM),
        (CodingScore, prompts.P4_SCORE_SYSTEM),
        (SelfIntroCritique, prompts.P3_SELF_INTRO_SYSTEM),
    ],
)
async def test_critique_requests_json_object_in_system_message(schema, system_prompt):
    model = CapturingStructuredModel()

    def factory(kind, requested_schema):
        assert kind == "critique"
        assert requested_schema is schema
        return model

    context.set_llm_factory(factory)
    try:
        await _critique(schema, system_prompt, "测试回答")
    finally:
        context.set_llm_factory(None)

    assert "json" in SCORING_OUTPUT_CONTRACT.lower()
    assert model.messages is not None
    actual_system_prompt = model.messages[0].content
    assert SCORING_OUTPUT_CONTRACT in actual_system_prompt
    assert UNTRUSTED_DATA_GUARD in actual_system_prompt
    assert "json" in actual_system_prompt.lower()


def test_repair_structured_output_handles_truncated_json():
    exception = OutputParserException(
        "parse failed",
        llm_output='{"score": 7.5, "dimensions": {"accuracy": 8, "depth": 6}',
    )

    result = _repair_structured_output(exception, Critique)

    assert result is not None
    assert result.score == 7.5
    assert result.dimensions["accuracy"] == 8


def test_repair_structured_output_unwraps_properties():
    exception = OutputParserException(
        "parse failed",
        llm_output=(
            '{"description":"critique","properties":'
            '{"score":6.0,"weakness_tags":["概念不清:索引"]}}'
        ),
    )

    result = _repair_structured_output(exception, Critique)

    assert result is not None
    assert result.score == 6.0
    assert result.weakness_tags == ["概念不清:索引"]


def test_repair_structured_output_unwraps_scalar_value():
    exception = OutputParserException(
        "parse failed",
        llm_output=(
            '{"properties":{"score":{"value":4.5,"type":"number"},'
            '"dimensions":{"accuracy":{"value":4.5},"depth":2.5}}}'
        ),
    )

    result = _repair_structured_output(exception, Critique)

    assert result is not None
    assert result.score == 4.5
    assert result.dimensions == {"accuracy": 4.5, "depth": 2.5}


def test_repair_structured_output_normalizes_typed_string_lists():
    exception = OutputParserException(
        "parse failed",
        llm_output=(
            '{"score":3.2,"dimensions":{"accuracy":1,"depth":0,"clarity":0},'
            '"weakness_tags":[{"type":"概念不清:缓存穿透"}],"key_points_missed":"布隆过滤器"}'
        ),
    )

    result = _repair_structured_output(exception, Critique)

    assert result is not None
    assert result.weakness_tags == ["概念不清:缓存穿透"]
    assert result.key_points_missed == ["布隆过滤器"]


def test_repair_structured_output_rejects_non_parser_error():
    assert _repair_structured_output(RuntimeError('{"score": 9}'), Critique) is None
