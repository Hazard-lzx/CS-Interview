"""LLM 顶层字段类型漂移的收敛测试。"""
import json

import pytest

from app.interview import guards, prompts
from app.quiz_evaluate import EvaluateError, parse_evaluation
from app.report_generate import ReportGenerateError, parse_report
from app.resume_parse import ResumeParseError, parse_resume
from app.scoring_audit import apply_score_audit


def test_report_parser_coerces_top_level_type_drift():
    report = parse_report(json.dumps({
        "dimension_scores": [
            {"basics": 80, "depth": 70, "coding": 60, "expression": 75},
        ],
        "summary": ["不应逐字符或按列表渲染"],
        "strengths": "表达清晰",
        "weaknesses": {"kp": "索引", "desc": "回表理解不足"},
        "suggestions": "复盘 B+ 树",
        "question_reviews": {
            "title": "MySQL 索引",
            "score": 7,
            "one_line_comment": "结构基本清楚",
        },
    }, ensure_ascii=False))

    assert "overallScore" not in report
    assert "dimensionScores" not in report
    assert report["summary"] == ""
    assert report["strengths"] == ["表达清晰"]
    assert report["weaknesses"] == [{"kp": "索引", "desc": "回表理解不足"}]
    assert report["suggestions"] == ["复盘 B+ 树"]
    assert len(report["questionReviews"]) == 1


def test_report_parser_accepts_missing_llm_scores_and_audit_fills_them():
    report = parse_report(json.dumps({
        "summary": "整体回答较为完整",
        "strengths": ["索引结构讲清楚了"],
        "weaknesses": [{"kp": "回表", "desc": "覆盖索引理解不足"}],
        "suggestions": ["复盘覆盖索引"],
        "question_reviews": [{"title": "MySQL 索引", "one_line_comment": "结构清楚"}],
    }, ensure_ascii=False))
    report, audit = apply_score_audit(report, [{
        "questionId": 1,
        "title": "MySQL 索引",
        "type": "bagu",
        "score": 8.0,
        "dimensions": {"accuracy": 8, "depth": 7, "clarity": 9},
    }])

    assert report["overallScore"] == audit["overallScore"] == 80
    assert report["dimensionScores"]["basics"] == 80
    assert report["questionReviews"][0]["score"] == 8.0


def test_report_prompt_delegates_scores_to_deterministic_audit():
    prompt = prompts.render_report("backend", 2, "评分明细", "对话记录")

    assert "overall_score" not in prompt
    assert "dimension_scores" not in prompt
    assert "summary" in prompt
    assert "strengths" in prompt


def test_report_guards_coerce_string_fields_without_character_iteration():
    report, _ = guards.apply_report_guards({
        "summary": [],
        "strengths": "表达清晰",
        "weaknesses": [{"kp": "索引", "desc": "回表理解不足"}],
        "suggestions": "复盘 B+ 树",
        "questionReviews": [],
    }, ["索引使用 B+ 树"])

    assert report["summary"] == ""
    assert report["strengths"] == ["表达清晰"]
    assert report["suggestions"] == ["复盘 B+ 树"]


def test_resume_parser_wraps_single_skill_and_project_objects():
    result = parse_resume(json.dumps({
        "skills": {"name": "Java", "level": "精通"},
        "projects": {
            "name": "面试系统",
            "role": "后端",
            "stack": "Spring Boot",
            "highlights": "实现 SSE 流式面试",
        },
        "education": {"school": "示例大学", "major": "计算机", "degree": "本科"},
    }, ensure_ascii=False))

    assert result["skills"] == [{"name": "Java", "level": "精通"}]
    assert result["projects"][0]["stack"] == ["Spring Boot"]
    assert result["projects"][0]["highlights"] == ["实现 SSE 流式面试"]


def test_resume_parser_treats_string_skills_as_one_item():
    result = parse_resume(json.dumps({
        "skills": "Java",
        "projects": [],
        "education": {},
    }, ensure_ascii=False))

    assert result["skills"] == [{"name": "Java", "level": "熟悉"}]


def test_quiz_parser_coerces_string_key_point_lists():
    result = parse_evaluation(json.dumps({
        "score": 80,
        "verdict": "correct",
        "key_points_hit": "B+树",
        "key_points_missed": "回表",
        "suggestion": "补充回表",
        "error_tags": "概念不清",
    }, ensure_ascii=False))

    assert result["keyPointsHit"] == ["B+树"]
    assert result["keyPointsMissed"] == ["回表"]
    assert result["errorTags"] == ["概念不清"]


def test_quiz_parser_repairs_unescaped_quotes():
    result = parse_evaluation(
        '{"score": 78, "verdict": "partial", '
        '"key_points_hit": ["B+树"], "suggestion": "补充 "回表" 原理"}'
    )

    assert result["score"] == 78
    assert result["keyPointsHit"] == ["B+树"]


@pytest.mark.parametrize(
    ("parser", "error"),
    [
        (parse_report, ReportGenerateError),
        (parse_resume, ResumeParseError),
        (parse_evaluation, EvaluateError),
    ],
)
def test_parsers_reject_non_object_top_level(parser, error):
    with pytest.raises(error):
        parser("[]")
