"""路由规则表驱动测试（M6，04 文档 §8）

覆盖：score × followup_depth × followup_max × 队列余量 × coding 状态的边界组合。
被测对象均为纯函数（无 LLM、无 IO）。
"""
import pytest

from app.interview.nodes import (
    route_after_code,
    route_after_critique,
    route_after_wait,
    route_to_next,
)


def st(**kw):
    """构造路由测试用的最小 state"""
    base = {
        "question_queue": [], "coding_enabled": False, "coding_question": None,
        "coding_done": False, "end_requested": False, "stage": "bagu",
        "critique": None, "followup_depth": 0, "followup_max": 2,
    }
    base.update(kw)
    return base


# ---------------- route_after_critique：score × depth × max × 追问问题 有无 ----------------

CRITIQUE_CASES = [
    # (描述, score, depth, fmax, followup_question, 队列, 期望)
    ("低分+可追问 → 追问",            6.5, 0, 2, "再谈谈B+树", [],           "followup_ask"),
    ("低分但深度用尽 → 到算法题",      6.5, 2, 2, "再谈谈B+树", [],           "coding_ask"),
    ("低分但无追问问题(降级) → 算法题", 6.5, 0, 2, None,         [],           "coding_ask"),
    ("分数达标 7.0 边界 → 不追问",     7.0, 0, 2, "再谈谈B+树", [],           "coding_ask"),
    ("分数 6.99 边界 → 追问",          6.99, 0, 2, "再谈谈",     [],           "followup_ask"),
    ("追问后仍有低分且可再追 → 追问",  5.0, 1, 3, "换个角度",   [],           "followup_ask"),
    ("追问后低分深度=1<max=2 → 追问",  4.0, 1, 2, "深挖",       [],           "followup_ask"),
    ("分数够高但队列有题 → 下一题",    8.0, 0, 2, "无关",       [{"title": "q2"}], "bagu_ask"),
    ("低分深度用尽且队列有题 → 下一题", 5.0, 2, 2, "无关",       [{"title": "q2"}], "bagu_ask"),
    ("低分深度用尽且到算法题 → coding", 5.0, 2, 2, "无关",       [],           "coding_ask"),
]


@pytest.mark.parametrize("desc,score,depth,fmax,fq,queue,expected", CRITIQUE_CASES)
def test_route_after_critique(desc, score, depth, fmax, fq, queue, expected):
    state = st(
        critique={"score": score, "followup_question": fq},
        followup_depth=depth, followup_max=fmax,
        question_queue=queue,
        coding_enabled=True, coding_question={"questionId": 9}, coding_done=False,
    )
    assert route_after_critique(state) == expected, desc


# ---------------- route_to_next：队列 × coding 状态 ----------------

NEXT_CASES = [
    ("队列有题 → bagu_ask",              st(question_queue=[{"title": "q"}]), "bagu_ask"),
    ("队列空+coding未做 → coding_ask",   st(coding_enabled=True, coding_question={"q": 1}), "coding_ask"),
    ("队列空+coding已做 → 收尾",         st(coding_enabled=True, coding_question={"q": 1}, coding_done=True), "closing_invite"),
    ("队列空+无coding题 → 收尾",         st(), "closing_invite"),
    ("队列空+coding关闭 → 收尾",         st(coding_enabled=False, coding_question={"q": 1}), "closing_invite"),
    ("队列空+无coding题(未启用) → 收尾", st(coding_enabled=True), "closing_invite"),
]


@pytest.mark.parametrize("desc,state,expected", NEXT_CASES)
def test_route_to_next(desc, state, expected):
    assert route_to_next(state) == expected, desc


# ---------------- route_after_wait：end × stage ----------------

WAIT_CASES = [
    ("自我介绍回答 → 暖场评分",     st(stage="self_intro"), "critique_self_intro"),
    ("八股回答 → 评分",            st(stage="bagu"), "critique_answer"),
    ("追问回答 → 评分",            st(stage="followup"), "critique_answer"),
    ("强制结束 → 直接收尾",        st(stage="bagu", end_requested=True), "closing_answer"),
    ("自我介绍时强制结束 → 收尾",  st(stage="self_intro", end_requested=True), "closing_answer"),
]


@pytest.mark.parametrize("desc,state,expected", WAIT_CASES)
def test_route_after_wait(desc, state, expected):
    assert route_after_wait(state) == expected, desc


# ---------------- route_after_code：end × skip × 队列 ----------------

CODE_CASES = [
    ("提交判题结果 → 代码点评",   st(judge_result={"result": "AC"}), "critique_code"),
    ("跳过且队列有题 → 下一题",   st(judge_result={"skipped": True}, question_queue=[{"title": "q"}]), "bagu_ask"),
    ("跳过且队列空 → 收尾",       st(judge_result={"skipped": True}), "closing_invite"),
    ("跳过且到算法题(不可能但防御)", st(judge_result={"skipped": True}, coding_enabled=True, coding_question={"q": 1}), "coding_ask"),
    ("判题时强制结束 → 收尾",     st(judge_result={"result": "AC"}, end_requested=True), "closing_answer"),
]


@pytest.mark.parametrize("desc,state,expected", CODE_CASES)
def test_route_after_code(desc, state, expected):
    assert route_after_code(state) == expected, desc
