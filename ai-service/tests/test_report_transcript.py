"""报告对话节选预算测试。"""
from types import SimpleNamespace

from app.report_generate import TRANSCRIPT_MAX_CHARS, build_transcript_digest


def test_transcript_digest_respects_total_budget_and_keeps_tail():
    messages = [
        SimpleNamespace(type="ai", content="开场" * 500),
        *[
            SimpleNamespace(type="human", content=f"回答{i}" + "内容" * 300)
            for i in range(20)
        ],
        SimpleNamespace(type="ai", content="结束语"),
    ]

    digest = build_transcript_digest(messages)

    assert len(digest) <= TRANSCRIPT_MAX_CHARS
    assert digest.startswith("[面试官] 开场")
    assert digest.endswith("[面试官] 结束语")
