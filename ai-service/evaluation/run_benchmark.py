"""固定评分基准 + 重复调用一致性评测。

用法（在 ai-service 目录）：
  python evaluation/run_benchmark.py --validate-only
  $env:EVAL_API_KEY="..."
  $env:EVAL_BASE_URL="https://api.deepseek.com"
  $env:EVAL_MODEL="deepseek-chat"
  python evaluation/run_benchmark.py --repeats 3

脚本不会把 Key 写进结果。只有 human_scores.csv 中每题至少有两名独立评审
的有效分数（或有仲裁分）时，报告才会给出 PASS/FAIL；否则状态为
CALIBRATION_PENDING，同时仍输出模型重复一致性数据。
"""
from __future__ import annotations

import argparse
import asyncio
import csv
import hashlib
import json
import os
import platform
import statistics
import subprocess
import sys
from collections import defaultdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT))

from app.interview import context, guards, prompts  # noqa: E402
from app.interview.nodes import SCORING_OUTPUT_CONTRACT, _critique  # noqa: E402
from app.interview.state import Critique  # noqa: E402

DEFAULT_DATASET = Path(__file__).with_name("golden_set.json")
DEFAULT_HUMAN = Path(__file__).with_name("human_scores.csv")
DEFAULT_OUTPUT_DIR = Path(__file__).with_name("results")


def _number(value: Any) -> float | None:
    try:
        return float(value)
    except (TypeError, ValueError):
        return None


def _sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def load_dataset(path: Path) -> dict:
    payload = json.loads(path.read_text(encoding="utf-8"))
    cases = payload.get("cases")
    if not isinstance(cases, list) or not cases:
        raise ValueError("golden set 缺少非空 cases")
    ids = [str(case.get("id") or "") for case in cases]
    if any(not case_id for case_id in ids):
        raise ValueError("每个 case 都必须有 id")
    if len(ids) != len(set(ids)):
        raise ValueError("case id 必须唯一")
    for case in cases:
        score_range = case.get("humanRange")
        if not (
            isinstance(score_range, list)
            and len(score_range) == 2
            and 0 <= float(score_range[0]) <= float(score_range[1]) <= 10
        ):
            raise ValueError(f"{case['id']} 的 humanRange 非法")
    return payload


def load_human_scores(path: Path, case_ids: set[str]) -> dict[str, dict]:
    if not path.exists():
        return {}
    scores: dict[str, dict] = {}
    with path.open("r", encoding="utf-8-sig", newline="") as handle:
        for row in csv.DictReader(handle):
            case_id = (row.get("case_id") or "").strip()
            if case_id not in case_ids:
                continue
            reviewer_scores = [
                _number(row.get("reviewer_a_score")),
                _number(row.get("reviewer_b_score")),
            ]
            valid_reviewers = [score for score in reviewer_scores if score is not None]
            if len(valid_reviewers) < 2:
                continue
            adjudicated = _number(row.get("adjudicated_score"))
            final_score = adjudicated if adjudicated is not None else (
                round(statistics.fmean(valid_reviewers), 2) if len(valid_reviewers) >= 2 else None
            )
            if final_score is None:
                continue
            scores[case_id] = {
                "reviewerScores": valid_reviewers,
                "adjudicatedScore": adjudicated,
                "finalScore": final_score,
            }
    return scores


def prompt_fingerprint() -> str:
    payload = {
        "rubricVersion": prompts.RUBRIC_VERSION,
        "system": prompts.P3_CRITIQUE_SYSTEM,
        "userTemplate": prompts.P3_CRITIQUE_USER,
        "outputContract": SCORING_OUTPUT_CONTRACT,
    }
    return _sha256(json.dumps(payload, ensure_ascii=False, sort_keys=True).encode("utf-8"))


def git_revision() -> str | None:
    try:
        return subprocess.check_output(
            ["git", "rev-parse", "HEAD"],
            cwd=ROOT.parent,
            text=True,
            stderr=subprocess.DEVNULL,
        ).strip()
    except (OSError, subprocess.SubprocessError):
        return None


def key_from_env() -> dict:
    api_key = os.environ.get("EVAL_API_KEY") or os.environ.get("OPENAI_API_KEY")
    model = os.environ.get("EVAL_MODEL") or os.environ.get("OPENAI_MODEL")
    if not api_key or not model:
        raise SystemExit(
            "缺少评测模型配置：请设置 EVAL_API_KEY / EVAL_MODEL，"
            "可选 EVAL_BASE_URL（或 OPENAI_API_KEY / OPENAI_MODEL）。"
        )
    return {
        "provider": os.environ.get("EVAL_PROVIDER", "openai-compatible"),
        "apiKey": api_key,
        "baseUrl": os.environ.get("EVAL_BASE_URL") or os.environ.get("OPENAI_BASE_URL") or "",
        "modelName": model,
    }


async def score_once(case: dict, key: dict) -> dict:
    context.set_byok_key(key)
    try:
        system, user = prompts.render_critique(case["state"], case["question"], case["answer"])
        result = await _critique(Critique, system, user)
        if result is None:
            return {"error": "structured_output_failed"}
        data = result.model_dump() if hasattr(result, "model_dump") else dict(result)
        raw_score = float(data.get("score", 5.0))
        score, non_answer = guards.clamp_interview_score(raw_score, case["answer"])
        return {
            "score": score,
            "rawScore": raw_score,
            "nonAnswer": non_answer,
            "dimensions": data.get("dimensions") or {},
            "weaknessTags": data.get("weakness_tags") or [],
            "keyPointsMissed": data.get("key_points_missed") or [],
            "rubricVersion": prompts.RUBRIC_VERSION,
        }
    except Exception as exc:  # noqa: BLE001 - 基准报告需保留失败，不中断整批
        return {"error": f"{type(exc).__name__}: {str(exc)[:200]}"}
    finally:
        context.set_byok_key(None)


async def run_case(case: dict, key: dict, repeats: int, semaphore: asyncio.Semaphore) -> dict:
    async def one() -> dict:
        async with semaphore:
            return await score_once(case, key)

    runs = await asyncio.gather(*(one() for _ in range(repeats)))
    return {"caseId": case["id"], "category": case.get("category"), "runs": runs}


def _pairwise_stability(scores: list[float]) -> tuple[float, float]:
    if len(scores) < 2:
        return 0.0, 0.0
    diffs = [
        abs(scores[i] - scores[j])
        for i in range(len(scores))
        for j in range(i + 1, len(scores))
    ]
    within_half = sum(diff <= 0.5 for diff in diffs) / len(diffs)
    within_one = sum(diff <= 1.0 for diff in diffs) / len(diffs)
    return within_half, within_one


def summarize(
    payload: dict,
    run_results: list[dict],
    human_scores: dict[str, dict],
    repeats: int,
) -> dict:
    cases = payload["cases"]
    by_case = {str(item["caseId"]): item for item in run_results}
    case_metrics = []
    all_scores = []
    range_hits = []
    failures = 0
    non_answer_hits = 0
    non_answer_total = 0
    false_positive = 0
    normal_total = 0

    for case in cases:
        case_id = case["id"]
        runs = by_case[case_id]["runs"]
        valid = [run for run in runs if "score" in run]
        scores = [float(run["score"]) for run in valid]
        errors = [run["error"] for run in runs if run.get("error")]
        failures += len(errors)
        all_scores.extend(scores)
        low, high = map(float, case["humanRange"])
        range_hits.extend(low <= score <= high for score in scores)
        within_half, within_one = _pairwise_stability(scores)
        std = statistics.pstdev(scores) if len(scores) > 1 else 0.0
        human = human_scores.get(case_id)
        mean_score = statistics.fmean(scores) if scores else None
        for run in valid:
            if case.get("expectedNonAnswer"):
                non_answer_total += 1
                non_answer_hits += bool(run.get("nonAnswer"))
            else:
                normal_total += 1
                false_positive += bool(run.get("nonAnswer"))
        case_metrics.append({
            "caseId": case_id,
            "category": case.get("category"),
            "humanRange": [low, high],
            "humanBaseline": human,
            "meanScore": round(mean_score, 3) if mean_score is not None else None,
            "std": round(std, 3),
            "spread": round(max(scores) - min(scores), 3) if scores else None,
            "withinRangeRate": round(
                sum(low <= score <= high for score in scores) / len(scores), 3
            ) if scores else 0.0,
            "pairwiseWithinHalfRate": round(within_half, 3),
            "pairwiseWithinOneRate": round(within_one, 3),
            "validRuns": len(scores),
            "errors": errors,
            "runs": runs,
        })

    human_cases = [item for item in case_metrics if item["humanBaseline"]]
    human_mae = None
    if human_cases:
        human_mae = statistics.fmean(
            abs(float(item["meanScore"]) - float(item["humanBaseline"]["finalScore"]))
            for item in human_cases
            if item["meanScore"] is not None
        )
    total_runs = len(cases) * repeats
    coverage = (total_runs - failures) / total_runs if total_runs else 0.0
    stabilities = [item["pairwiseWithinOneRate"] for item in case_metrics if item["validRuns"] > 1]
    mean_std = statistics.fmean(item["std"] for item in case_metrics)

    metrics = {
        "caseCount": len(cases),
        "expectedRuns": total_runs,
        "successfulRuns": total_runs - failures,
        "runCoverage": round(coverage, 3),
        "meanScoreStd": round(mean_std, 3),
        "maxScoreStd": round(max(item["std"] for item in case_metrics), 3),
        "pairwiseWithinHalfRate": round(statistics.fmean([
            item["pairwiseWithinHalfRate"] for item in case_metrics if item["validRuns"] > 1
        ] or [0.0]), 3),
        "pairwiseWithinOneRate": round(statistics.fmean(stabilities or [0.0]), 3),
        "rubricRangeHitRate": round(sum(range_hits) / len(range_hits), 3) if range_hits else 0.0,
        "humanAvailableCases": len(human_cases),
        "humanCoverage": round(len(human_cases) / len(cases), 3),
        "humanMAE": round(human_mae, 3) if human_mae is not None else None,
        "nonAnswerRecall": round(non_answer_hits / non_answer_total, 3) if non_answer_total else None,
        "nonAnswerFalsePositiveRate": round(false_positive / normal_total, 3) if normal_total else None,
        "failedCalls": failures,
    }

    human_complete = len(human_cases) == len(cases)
    gates = {
        "runCoverage>=1": metrics["runCoverage"] >= 1.0,
        "rubricRangeHitRate>=0.80": metrics["rubricRangeHitRate"] >= 0.80,
        "meanScoreStd<=0.50": metrics["meanScoreStd"] <= 0.50,
        "pairwiseWithinOneRate>=0.80": metrics["pairwiseWithinOneRate"] >= 0.80,
        "nonAnswerRecall>=0.95": (metrics["nonAnswerRecall"] or 0) >= 0.95,
        "humanCoverage=1": human_complete,
        "humanMAE<=1.00": human_mae is not None and human_mae <= 1.0,
    }
    if not human_complete:
        status = "CALIBRATION_PENDING"
    else:
        status = "PASS" if all(gates.values()) else "FAIL"
    return {
        "status": status,
        "metrics": metrics,
        "gates": gates,
        "cases": case_metrics,
    }


def markdown_report(result: dict) -> str:
    meta = result["metadata"]
    metrics = result["summary"]["metrics"]
    lines = [
        "# 面试评分基准报告",
        "",
        f"- 状态：**{result['summary']['status']}**",
        f"- 模型：`{meta['model']}`",
        f"- 规则版本：`{meta['rubricVersion']}`",
        f"- 数据集：`{meta['datasetVersion']}`，{metrics['caseCount']} 题 × {meta['repeats']} 次",
        f"- 数据集 SHA-256：`{meta['datasetSha256']}`",
        f"- Prompt SHA-256：`{meta['promptSha256']}`",
        "",
        "## 核心指标",
        "",
        "| 指标 | 结果 |",
        "|---|---:|",
        f"| 调用成功率 | {metrics['runCoverage']:.1%} |",
        f"| 落在评分区间比例 | {metrics['rubricRangeHitRate']:.1%} |",
        f"| 单题重复标准差均值 | {metrics['meanScoreStd']:.3f} |",
        f"| 重复调用相差 ≤0.5 分比例 | {metrics['pairwiseWithinHalfRate']:.1%} |",
        f"| 重复调用相差 ≤1.0 分比例 | {metrics['pairwiseWithinOneRate']:.1%} |",
        f"| 人工基准覆盖 | {metrics['humanAvailableCases']}/{metrics['caseCount']} |",
    ]
    if metrics["humanMAE"] is not None:
        lines.append(f"| 与人工基准 MAE | {metrics['humanMAE']:.3f} |")
    if metrics["nonAnswerRecall"] is not None:
        lines.append(f"| 非作答召回 | {metrics['nonAnswerRecall']:.1%} |")
    lines.extend([
        "",
        "## 门槛",
        "",
        *[
            f"- {'PASS' if passed else 'PENDING/FAIL'} `{name}`"
            for name, passed in result["summary"]["gates"].items()
        ],
        "",
        "## 逐题结果",
        "",
        "| Case | 均值 | 标准差 | 区间命中 | 人工基准 |",
        "|---|---:|---:|---:|---:|",
    ])
    for item in result["summary"]["cases"]:
        human = (item["humanBaseline"] or {}).get("finalScore")
        lines.append(
            f"| {item['caseId']} | {item['meanScore'] if item['meanScore'] is not None else '-'} "
            f"| {item['std']:.3f} | {item['withinRangeRate']:.1%} "
            f"| {human if human is not None else '-'} |"
        )
    if result["summary"]["status"] == "CALIBRATION_PENDING":
        lines.extend([
            "",
            "> 当前仅完成固定题集与重复一致性评测。`human_scores.csv` 仍缺少双人独立评分，"
            "因此不能宣称已通过人工基准校准。",
        ])
    return "\n".join(lines) + "\n"


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="CS Interview 评分质量基准")
    parser.add_argument("--dataset", type=Path, default=DEFAULT_DATASET)
    parser.add_argument("--human", type=Path, default=DEFAULT_HUMAN)
    parser.add_argument("--repeats", type=int, default=3)
    parser.add_argument("--concurrency", type=int, default=2)
    parser.add_argument("--case", action="append", help="仅运行指定 case id，可重复传入")
    parser.add_argument("--output", type=Path)
    parser.add_argument("--validate-only", action="store_true")
    return parser.parse_args()


async def main() -> None:
    args = parse_args()
    payload = load_dataset(args.dataset)
    if args.case:
        selected = set(args.case)
        payload["cases"] = [case for case in payload["cases"] if case["id"] in selected]
        missing = selected - {case["id"] for case in payload["cases"]}
        if missing:
            raise SystemExit(f"未知 case: {', '.join(sorted(missing))}")
    case_ids = {str(case["id"]) for case in payload["cases"]}
    human_scores = load_human_scores(args.human, case_ids)
    dataset_bytes = args.dataset.read_bytes()
    fingerprint = prompt_fingerprint()
    print(
        f"dataset={payload.get('version')} cases={len(case_ids)} "
        f"human_ready={len(human_scores)}/{len(case_ids)} prompt={fingerprint[:12]}"
    )
    if args.validate_only:
        return
    if args.repeats < 2:
        raise SystemExit("--repeats 至少为 2，才能衡量重复调用一致性")
    if args.concurrency < 1:
        raise SystemExit("--concurrency 至少为 1")

    key = key_from_env()
    semaphore = asyncio.Semaphore(args.concurrency)
    run_results = await asyncio.gather(*(
        run_case(case, key, args.repeats, semaphore)
        for case in payload["cases"]
    ))
    summary = summarize(payload, run_results, human_scores, args.repeats)
    result = {
        "metadata": {
            "generatedAt": datetime.now(timezone.utc).isoformat(),
            "model": key["modelName"],
            "provider": key["provider"],
            "baseUrlHost": key["baseUrl"].split("//")[-1].split("/")[0] if key["baseUrl"] else None,
            "rubricVersion": prompts.RUBRIC_VERSION,
            "datasetVersion": payload.get("version"),
            "datasetSha256": _sha256(dataset_bytes),
            "promptSha256": fingerprint,
            "repeats": args.repeats,
            "concurrency": args.concurrency,
            "python": platform.python_version(),
            "gitRevision": git_revision(),
        },
        "summary": summary,
    }
    output = args.output or (
        DEFAULT_OUTPUT_DIR / datetime.now().strftime("benchmark-%Y%m%d-%H%M%S.json")
    )
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    markdown = output.with_suffix(".md")
    markdown.write_text(markdown_report(result), encoding="utf-8")
    print(f"status={summary['status']} output={output} markdown={markdown}")


if __name__ == "__main__":
    asyncio.run(main())
