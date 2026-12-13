"""固定评分基准的数据契约与统计口径测试（不调用真实模型）。"""
from pathlib import Path

from evaluation.run_benchmark import load_dataset, summarize


DATASET = Path(__file__).resolve().parent.parent / "evaluation" / "golden_set.json"


def test_golden_set_is_valid_and_covers_guard_cases():
    payload = load_dataset(DATASET)
    cases = payload["cases"]

    assert len(cases) == 20
    assert len({case["id"] for case in cases}) == len(cases)
    assert sum(case["expectedNonAnswer"] for case in cases) == 2
    assert {case["category"].split(".")[0] for case in cases} >= {
        "mysql", "redis", "java", "network", "spring", "kafka", "guard",
    }


def test_summary_marks_human_calibration_pending_without_two_raters():
    payload = {
        "version": "test",
        "cases": [{
            "id": "case-1",
            "category": "test",
            "humanRange": [7.0, 9.0],
            "expectedNonAnswer": False,
        }],
    }
    run_results = [{
        "caseId": "case-1",
        "runs": [
            {"score": 8.0, "nonAnswer": False},
            {"score": 8.0, "nonAnswer": False},
        ],
    }]

    summary = summarize(payload, run_results, {}, repeats=2)

    assert summary["status"] == "CALIBRATION_PENDING"
    assert summary["metrics"]["runCoverage"] == 1.0
    assert summary["metrics"]["pairwiseWithinHalfRate"] == 1.0
    assert summary["gates"]["humanCoverage=1"] is False
