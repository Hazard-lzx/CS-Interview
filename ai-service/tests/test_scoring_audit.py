"""确定性总分审计与报告覆盖测试。"""
from app.scoring_audit import apply_score_audit, build_score_audit


def test_score_audit_uses_latest_followup_and_coding_weight():
    scores = [
        {
            "questionId": 1, "title": "MySQL 索引", "type": "bagu", "score": 4.0,
            "dimensions": {"accuracy": 4, "depth": 3, "clarity": 6},
        },
        {
            "questionId": 1, "title": "MySQL 索引", "type": "bagu", "score": 8.0,
            "dimensions": {"accuracy": 8, "depth": 7, "clarity": 9},
        },
        {
            "questionId": 2, "title": "Redis 缓存", "type": "bagu", "score": 6.0,
            "dimensions": {"accuracy": 6, "depth": 5, "clarity": 7},
        },
        {
            "questionId": 3, "title": "两数之和", "type": "coding", "score": 9.0,
            "dimensions": {},
        },
    ]

    audit = build_score_audit(scores)

    assert audit["questionCount"] == 3
    assert audit["attemptCount"] == 4
    assert audit["weightedMean10"] == 7.86
    assert audit["overallScore"] == 79
    assert audit["dimensionScores"] == {
        "basics": 70,
        "depth": 70,
        "coding": 90,
        "expression": 83,
    }
    assert audit["items"][0]["score"] == 8.0
    assert audit["items"][0]["attemptCount"] == 2
    assert audit["items"][0]["attemptScores"] == [4.0, 8.0]
    assert audit["attemptPolicy"] == "latest_attempt"
    assert audit["items"][-1]["weight"] == 1.5


def test_apply_score_audit_overrides_llm_numbers_but_keeps_comment():
    report = {
        "overallScore": 95,
        "dimensionScores": {"basics": 99, "depth": 99, "coding": 99, "expression": 99},
        "summary": "总体不错",
        "questionReviews": [
            {
                "title": "MySQL 索引",
                "score": 9.9,
                "oneLineComment": "B+ 树结构讲清楚了",
                "referenceAnswerLink": "/questions/1",
            },
        ],
    }
    scores = [{
        "questionId": 1, "title": "MySQL 索引", "type": "bagu", "score": 7.0,
        "dimensions": {"accuracy": 7, "depth": 6, "clarity": 8},
        "rubricVersion": "p3-test",
    }]

    audited, audit = apply_score_audit(report, scores)

    assert audited["overallScore"] == audit["overallScore"] == 70
    assert audited["dimensionScores"]["basics"] == 70
    assert audited["questionReviews"][0]["score"] == 7.0
    assert audited["questionReviews"][0]["oneLineComment"] == "B+ 树结构讲清楚了"
    assert audited["questionReviews"][0]["referenceAnswerLink"] == "/questions/1"
    assert audited["questionReviews"][0]["attemptScores"] == [7.0]
    assert audited["scoreBreakdown"]["quality"]["rubricVersions"] == ["p3-test"]


def test_empty_scores_produce_explainable_zero_report():
    audit = build_score_audit([])

    assert audit["overallScore"] == 0
    assert audit["questionCount"] == 0
    assert audit["items"] == []
    assert audit["formula"]


def test_overall_score_uses_half_up_rounding():
    audit = build_score_audit([
        {"questionId": 1, "type": "bagu", "title": "A", "score": 8.0},
        {"questionId": 2, "type": "bagu", "title": "B", "score": 7.7},
    ])

    assert audit["weightedMean10"] == 7.85
    assert audit["overallScore"] == 79
