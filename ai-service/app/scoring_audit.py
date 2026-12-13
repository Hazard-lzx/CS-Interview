"""面试评分审计：把逐题结构化评分聚合成可复算、可解释的总分。

模型负责单题语义判断，系统负责总分计算。这样面试报告中的总分不再依赖
报告模型再次生成一个无法追溯的数字。
"""
from __future__ import annotations

from decimal import Decimal, ROUND_HALF_UP
from statistics import fmean
from typing import Any

SCORING_METHOD = "question_weighted_mean"
SCORING_FORMULA = "round(Σ(题目分 × 权重) / Σ权重 × 10)"
ATTEMPT_POLICY = "latest_attempt"
DEFAULT_WEIGHTS = {"coding": 1.5, "other": 1.0}
DIMENSION_KEYS = ("basics", "depth", "coding", "expression")


def _number(value: Any, fallback: float | None = None) -> float | None:
    try:
        return float(value)
    except (TypeError, ValueError):
        return fallback


def _clamp(value: float, lo: float = 0.0, hi: float = 10.0) -> float:
    return max(lo, min(hi, value))


def _round_half_up(value: float, places: int = 0) -> float:
    quantum = Decimal("1").scaleb(-places)
    return float(Decimal(str(value)).quantize(quantum, rounding=ROUND_HALF_UP))


def _question_key(entry: dict, index: int) -> str:
    qid = entry.get("questionId")
    if qid is not None:
        return f"{entry.get('type') or 'question'}:{qid}"
    title = str(entry.get("title") or "").strip()
    return f"{entry.get('type') or 'question'}:{title or index}"


def _resolve_attempts(scores: list[dict]) -> list[dict]:
    """同一题的追问作答只计最后一次，避免一次纠错被重复惩罚。"""
    resolved: dict[str, dict] = {}
    order: list[str] = []
    for index, raw in enumerate(scores):
        if not isinstance(raw, dict):
            continue
        key = _question_key(raw, index)
        item = dict(raw)
        item["_attemptCount"] = int((resolved.get(key) or {}).get("_attemptCount") or 0) + 1
        if key not in resolved:
            order.append(key)
        resolved[key] = item
    return [resolved[key] for key in order]


def _measured_dimension(item: dict, name: str) -> float | None:
    dimensions = item.get("dimensions")
    if isinstance(dimensions, dict):
        value = _number(dimensions.get(name))
        if value is not None:
            return _round_half_up(_clamp(value) * 10, 1)
    return None


def build_score_audit(scores: list[dict] | None) -> dict:
    """返回总分、维度分、计算公式和逐题贡献。

    同题多次尝试按最新一次计入总分，但 attemptScores 保留全部原始分数；
    dimensionScores 仅输出实际测到的维度（例如未考编程时没有 coding）。
    """
    attempts = [item for item in (scores or []) if isinstance(item, dict)]
    attempt_scores: dict[str, list[float]] = {}
    for index, item in enumerate(attempts):
        key = _question_key(item, index)
        attempt_scores.setdefault(key, []).append(_round_half_up(_clamp(_number(item.get("score"), 0.0) or 0.0), 1))
    resolved = _resolve_attempts(attempts)
    if not resolved:
        return {
            "method": SCORING_METHOD,
            "formula": SCORING_FORMULA,
            "attemptPolicy": ATTEMPT_POLICY,
            "weights": DEFAULT_WEIGHTS,
            "questionCount": 0,
            "attemptCount": 0,
            "weightedMean10": 0.0,
            "overallScore": 0,
            "dimensionScores": {},
            "quality": {
                "nonAnswerQuestions": 0,
                "degradedQuestions": 0,
                "skippedQuestions": 0,
                "rubricVersions": [],
                "modelNames": [],
            },
            "items": [],
        }

    normalized = []
    for item in resolved:
        score10 = _clamp(_number(item.get("score"), 0.0) or 0.0)
        weight = DEFAULT_WEIGHTS["coding"] if item.get("type") == "coding" else DEFAULT_WEIGHTS["other"]
        normalized.append((item, score10, weight, score10 * weight))

    total_weight = sum(weight for _, _, weight, _ in normalized)
    total_points = sum(points for _, _, _, points in normalized)
    weighted_mean10 = total_points / total_weight if total_weight else 0.0
    overall_score = int(_round_half_up(weighted_mean10 * 10))

    basics = [
        score10 * 10
        for item, score10, _, _ in normalized
        if item.get("type") != "coding"
    ]
    coding = [
        score10 * 10
        for item, score10, _, _ in normalized
        if item.get("type") == "coding"
    ]
    depth = []
    expression = []
    for item, score10, _, _ in normalized:
        measured_depth = _measured_dimension(item, "depth")
        measured_clarity = _measured_dimension(item, "clarity")
        depth.append(score10 * 10 if measured_depth is None else measured_depth)
        expression.append(score10 * 10 if measured_clarity is None else measured_clarity)
    dimensions = {}
    if basics:
        dimensions["basics"] = int(_round_half_up(fmean(basics)))
    if depth:
        dimensions["depth"] = int(_round_half_up(fmean(depth)))
    if coding:
        dimensions["coding"] = int(_round_half_up(fmean(coding)))
    if expression:
        dimensions["expression"] = int(_round_half_up(fmean(expression)))

    items = []
    for item, score10, weight, points in normalized:
        key = _question_key(item, len(items))
        items.append({
            "questionId": item.get("questionId"),
            "title": item.get("title") or "未命名题目",
            "type": item.get("type") or "bagu",
            "score": _round_half_up(score10, 1),
            "weight": weight,
            "weightedPoints": _round_half_up(points, 1),
            "contributionPct": _round_half_up(points / total_points * 100, 1) if total_points else 0.0,
            "dimensions": item.get("dimensions") or {},
            "weaknessTags": item.get("weaknessTags") or [],
            "attemptCount": item.get("_attemptCount") or 1,
            "attemptScores": attempt_scores.get(key) or [_round_half_up(score10, 1)],
            "nonAnswer": bool(item.get("nonAnswer")),
            "degraded": bool(item.get("degraded")),
            "skipped": bool(item.get("skipped")),
            "rubricVersion": item.get("rubricVersion"),
            "modelName": item.get("modelName"),
        })

    rubric_versions = sorted({
        str(item["rubricVersion"])
        for item in items
        if item.get("rubricVersion")
    })
    model_names = sorted({
        str(item["modelName"])
        for item in items
        if item.get("modelName")
    })
    return {
        "method": SCORING_METHOD,
        "formula": SCORING_FORMULA,
        "attemptPolicy": ATTEMPT_POLICY,
        "weights": DEFAULT_WEIGHTS,
        "questionCount": len(resolved),
        "attemptCount": len(attempts),
        "weightedMean10": _round_half_up(weighted_mean10, 2),
        "overallScore": max(0, min(100, overall_score)),
        "dimensionScores": dimensions,
        "quality": {
            "nonAnswerQuestions": sum(1 for item in items if item["nonAnswer"]),
            "degradedQuestions": sum(1 for item in items if item["degraded"]),
            "skippedQuestions": sum(1 for item in items if item["skipped"]),
            "rubricVersions": rubric_versions,
            "modelNames": model_names,
        },
        "items": items,
    }


def apply_score_audit(report: dict, scores: list[dict] | None) -> tuple[dict, dict]:
    """用确定性审计覆盖 LLM 报告里的总分/维度分/逐题分。"""
    audit = build_score_audit(scores)
    report["overallScore"] = audit["overallScore"]
    report["dimensionScores"] = audit["dimensionScores"]

    existing_reviews = [
        review for review in (report.get("questionReviews") or [])
        if isinstance(review, dict)
    ]
    comments: dict[str, str] = {}
    links: dict[str, str] = {}
    for review in existing_reviews:
        title = str(review.get("title") or "").strip()
        if title:
            comments[title] = str(
                review.get("oneLineComment") or review.get("one_line_comment") or ""
            ).strip()
            link = review.get("referenceAnswerLink") or review.get("reference_answer_link")
            if link:
                links[title] = str(link)

    canonical_reviews = []
    for index, item in enumerate(audit["items"]):
        comment = comments.get(str(item["title"])) or ""
        if not comment and index < len(existing_reviews):
            fallback = existing_reviews[index]
            comment = str(
                fallback.get("oneLineComment") or fallback.get("one_line_comment") or ""
            ).strip()
        link = links.get(str(item["title"]))
        if not link and index < len(existing_reviews):
            fallback = existing_reviews[index]
            fallback_link = fallback.get("referenceAnswerLink") or fallback.get("reference_answer_link")
            link = str(fallback_link) if fallback_link else None
        canonical_reviews.append({
            "title": item["title"],
            "score": item["score"],
            "oneLineComment": comment,
            "weight": item["weight"],
            "contributionPct": item["contributionPct"],
            "dimensions": item["dimensions"],
            "weaknessTags": item["weaknessTags"],
            "attemptCount": item["attemptCount"],
            "attemptScores": item["attemptScores"],
            "nonAnswer": item["nonAnswer"],
            "degraded": item["degraded"],
            "referenceAnswerLink": link,
        })
    report["questionReviews"] = canonical_reviews
    report["scoreBreakdown"] = audit
    return report, audit
