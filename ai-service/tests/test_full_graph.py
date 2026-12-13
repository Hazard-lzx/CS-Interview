"""mock LLM 全图集成测试

覆盖：完整流程（开场→自我介绍→八股含连续追问→算法题 interrupt→判题恢复→
收尾反问→final）、跳过路径、强制结束路径、SSE 桥接（token/stage/error 事件、
双 Agent tags 隔离）、以及「重启进程凭 thread_id 无损续跑」（换图实例同
InMemorySaver 模拟）。

运行：cd ai-service && python -m pytest tests/test_full_graph.py -q
"""
import asyncio
import json

import pytest
from langchain_core.language_models.fake_chat_models import GenericFakeChatModel
from langchain_core.messages import AIMessage
from langgraph.checkpoint.memory import InMemorySaver
from langgraph.types import Command

from app.interview import context
from app.interview.graph import build_graph
from app.interview.nodes import InterviewLLMError


# ---------------- mock LLM ----------------

class ScriptedInterviewer:
    """按调用序返回固定文本；astream 逐块吐出（模拟 token 流）"""

    def __init__(self, replies: list[str]):
        self.replies = list(replies)
        self.prompts: list[list] = []

    async def astream(self, messages):
        self.prompts.append([getattr(m, "content", m) for m in messages])
        text = self.replies.pop(0) if self.replies else "（剧本耗尽）"
        for ch in text:
            yield _Chunk(ch)


class _Chunk:
    def __init__(self, content):
        self.content = content


class ScriptedCritique:
    """按调用序返回固定结构化 dict（模拟 with_structured_output）"""

    def __init__(self, results: list[dict]):
        self.results = list(results)
        self.calls = 0

    async def ainvoke(self, messages):
        self.calls += 1
        return self.results.pop(0) if self.results else {"score": 8.0}


def make_factory(interviewer_replies: list[str], critique_results: list[dict]):
    interviewer = ScriptedInterviewer(interviewer_replies)
    critique = ScriptedCritique(critique_results)

    def factory(kind, schema=None):
        return interviewer if kind == "interviewer" else critique

    return factory, interviewer, critique


async def run_until_pause(graph, inp, config) -> list[tuple]:
    """推进图直到 interrupt 暂停/END，收集自定义事件"""
    events = []
    async for ev in graph.astream_events(inp, config, version="v2"):
        if ev.get("event") == "on_custom_event":
            events.append((ev.get("name"), ev.get("data")))
    return events


def initial_state(**overrides) -> dict:
    """两道八股 + 一道算法题的标准测试局"""
    state = {
        "messages": [],
        "resume_context": None,
        "session_id": "1", "user_id": "1", "thread_id": "interview-1",
        "position_type": "backend", "interview_type": "technical", "difficulty": 2,
        "question_queue": [
            {"questionId": 31, "title": "讲讲 MySQL 索引", "kpId": 21, "keyPoints": "B+树;聚簇;回表"},
            {"questionId": 32, "title": "讲讲事务隔离级别", "kpId": 22},
        ],
        "current_question": None,
        "question_index": 0, "question_count": 3,
        "followup_depth": 0, "followup_max": 2,
        "coding_enabled": True,
        "covered_highlights": [],
        "critique": None, "scores": [],
        "coding_question": {"questionId": 101, "title": "两数之和", "type": 3, "kpId": 5},
        "judge_result": None,
        "stage": "init", "finished": False,
        "end_requested": False, "coding_done": False,
        "closing_question": None, "dig_point": None,
    }
    state.update(overrides)
    return state


def msg(text: str) -> Command:
    return Command(resume={"action": "message", "content": text})


# ---------------- 完整流程 ----------------

@pytest.mark.asyncio
async def test_full_interview_flow():
    """开场→自我介绍→八股(低分追问→达标)→第二题→算法题 interrupt→判题恢复→反问→final"""
    factory, interviewer, critique = make_factory(
        # 提问官 10 次发言：open/self_intro/q1/followup/q2/coding/点评/邀请/答反问/结束语
        ["大家好我是老王。", "请先做个自我介绍。", "第一题：讲讲 MySQL 索引。",
         "追问：B+ 树和 B 树的区别？", "第二题：讲讲事务隔离级别。",
         "下面进入编程环节：两数之和。", "点评：整体不错，复杂度可以优化。",
         "你有什么想问我的吗？", "我们的技术栈是 Java + Redis。", "感谢参与，报告稍后生成。"],
        # 评分官 5 次：自我介绍/q1低分/q1追问后/q2/编码打分
        [{"strengths_summary": "基础扎实", "dig_point": "秒杀系统的库存一致性"},
         {"score": 5.5, "dimensions": {"accuracy": 5, "depth": 5, "clarity": 6},
          "weakness_tags": ["概念不清:B+树"], "need_followup": True,
          "followup_question": "B+ 树和 B 树的区别？", "key_points_missed": ["回表"]},
         {"score": 8.0, "dimensions": {"accuracy": 8, "depth": 8, "clarity": 8},
          "weakness_tags": [], "need_followup": False,
          "followup_question": None, "key_points_missed": []},
         {"score": 8.5, "dimensions": {"accuracy": 9, "depth": 8, "clarity": 8},
          "weakness_tags": [], "need_followup": False,
          "followup_question": None, "key_points_missed": []},
         {"score": 8.5, "weakness_tags": ["复杂度欠优:哈希解法"]}],
    )
    context.set_llm_factory(factory)
    try:
        saver = InMemorySaver()
        graph = build_graph(saver)
        config = {"configurable": {"thread_id": "interview-1"}}

        # 1) 启动：open + self_intro_ask → wait_user 暂停
        events = await run_until_pause(graph, initial_state(), config)
        snap = await graph.aget_state(config)
        assert set(snap.next) == {"wait_user"}
        assert snap.values["stage"] == "self_intro"
        assert ("stage", {"stage": "open", "index": 0, "total": 3}) in events

        # 2) 自我介绍 → 暖场评分（dig_point 提取）→ 第一题 → 暂停
        await run_until_pause(graph, msg("我叫张三，会 Spring Boot 和 Redis"), config)
        snap = await graph.aget_state(config)
        assert snap.values["stage"] == "bagu"
        assert snap.values["question_index"] == 1
        assert snap.values["dig_point"] == "秒杀系统的库存一致性"
        assert len(snap.values["question_queue"]) == 1

        # 3) 第一题低分回答 → 追问（followup_depth 0→1）
        await run_until_pause(graph, msg("索引就是 B+ 树吧，反正很快"), config)
        snap = await graph.aget_state(config)
        assert snap.values["stage"] == "followup"
        assert snap.values["followup_depth"] == 1
        assert snap.values["scores"][0]["score"] == 5.5
        assert snap.values["scores"][0]["weaknessTags"] == ["概念不清:B+树"]

        # 4) 追问后达标 → 第二题
        await run_until_pause(graph, msg("B+ 树非叶子节点不存数据，叶子成链表"), config)
        snap = await graph.aget_state(config)
        assert snap.values["stage"] == "bagu"
        assert snap.values["question_index"] == 2
        assert snap.values["followup_depth"] == 0  # 新题追问计数重置
        assert len(snap.values["scores"]) == 2

        # 5) 第二题达标 → 算法题 → wait_code 暂停（interrupt）
        events = await run_until_pause(graph, msg("读已提交、可重复读那些"), config)
        snap = await graph.aget_state(config)
        assert set(snap.next) == {"wait_code"}
        assert snap.values["stage"] == "coding"
        # interrupt 事件在流内可见 + 快照可取（断线重连恢复 Monaco 的两条路径）
        intr_events = [d for n, d in events if n == "interrupt"]
        assert intr_events and intr_events[0]["reason"] == "coding"
        assert intr_events[0]["questionId"] == 101

        # 6) 「重启进程」：换一个图实例（同 checkpointer），凭 thread_id 无损续跑
        graph2 = build_graph(saver)
        snap2 = await graph2.aget_state(config)
        assert set(snap2.next) == {"wait_code"}
        from app.interview.api import _pending_interrupt, _waiting_for
        assert _waiting_for(snap2) == "code"
        assert (_pending_interrupt(snap2) or {}).get("reason") == "coding"

        # 7) 判题结果回填 → 代码点评 → 队列用尽+coding 完成 → 收尾邀请
        events = await run_until_pause(
            graph2,
            Command(resume={"action": "submit", "judgeResult": {
                "result": "AC", "passedCases": 10, "totalCases": 10,
                "timeMs": 38, "memoryKb": 18432, "language": "java", "code": "class Solution {}",
            }}),
            config,
        )
        snap = await graph2.aget_state(config)
        assert set(snap.next) == {"wait_closing"}
        assert snap.values["coding_done"] is True
        # 4 条评分：q1(5.5) → q1追问后(8.0) → q2(8.5) → coding(8.5)，同题追问累积入 scores
        assert len(snap.values["scores"]) == 4
        coding_entry = snap.values["scores"][-1]
        assert coding_entry["type"] == "coding" and coding_entry["score"] == 8.5
        # P4 点评正文进了消息流（critique_code 的点评外发）
        assert any("复杂度" in getattr(m, "content", "") for m in snap.values["messages"])

        # 8) 反问一轮 → 面试官作答 + 结束语 → final
        events = await run_until_pause(graph2, msg("你们技术栈是什么？"), config)
        snap = await graph2.aget_state(config)
        assert snap.values["finished"] is True
        assert not snap.next
        finals = [d for n, d in events if n == "final"]
        assert finals and finals[0]["reportStatus"] == "GENERATING"

        # 汇总断言：提问官恰好 10 次发言（无重复执行），评分官 5 次
        assert len(interviewer.prompts) == 10, [p[-1][:30] for p in interviewer.prompts]
        assert critique.calls == 5
        # 消息流：10 AI + 5 Human（自我介绍/两题回答/追问回答/反问）
        humans = [m for m in snap.values["messages"] if getattr(m, "type", "") == "human"]
        assert len(humans) == 5
    finally:
        context.set_llm_factory(None)


# ---------------- 消息幂等 ----------------

@pytest.mark.asyncio
async def test_same_request_id_is_idempotent(monkeypatch):
    """API 重复投递只回放状态；绕过 API 直写图时也走 no-op，不重复评分。"""
    from app.interview import api
    from app.schemas import MessageRequest

    factory, interviewer, critique = make_factory(
        ["开场。", "请自我介绍。", "第一题。"],
        [{"strengths_summary": "表达清楚", "dig_point": None}],
    )
    context.set_llm_factory(factory)
    try:
        thread_id = "interview-idempotent"
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": thread_id}}
        await run_until_pause(graph, initial_state(thread_id=thread_id), config)

        async def fake_get_graph():
            return graph

        monkeypatch.setattr(api, "get_graph", fake_get_graph)

        request = MessageRequest.model_validate({
            "content": "我叫张三，熟悉 Redis。",
            "requestId": "request-1",
        })
        headers = {
            "x_user_id": 1,
            "x_ai_provider": "",
            "x_ai_key": "",
            "x_ai_model": "",
            "x_ai_base_url": "",
            "x_ai_key_id": None,
        }

        first = await api.interview_message(thread_id, request, **headers)
        await _consume_stream(first)
        before = await graph.aget_state(config)
        prompt_count = len(interviewer.prompts)
        critique_count = critique.calls
        human_count = len([
            m for m in before.values["messages"] if getattr(m, "type", "") == "human"
        ])

        duplicate = await api.interview_message(thread_id, request, **headers)
        duplicate_frames = await _consume_stream(duplicate)
        after_api = await graph.aget_state(config)

        stage = [data for name, data in duplicate_frames if name == "stage"]
        assert stage and stage[0]["duplicate"] is True
        assert after_api.values["processed_message_ids"] == ["request-1"]
        assert len(interviewer.prompts) == prompt_count
        assert critique.calls == critique_count
        assert len([
            m for m in after_api.values["messages"] if getattr(m, "type", "") == "human"
        ]) == human_count

        # 即使绕过 API 直接恢复同一个 checkpoint，图内第二道判重也不能重复写消息。
        duplicate_events = await run_until_pause(
            graph,
            Command(resume={
                "action": "message",
                "content": "重复内容不应被追加",
                "requestId": "request-1",
            }),
            config,
        )
        assert any(name == "message_done" for name, _ in duplicate_events)
        after_graph = await graph.aget_state(config)
        assert len([
            m for m in after_graph.values["messages"] if getattr(m, "type", "") == "human"
        ]) == human_count
        assert set(after_graph.next) == {"wait_user"}
    finally:
        context.set_llm_factory(None)


# ---------------- 跳过算法题路径 ----------------

@pytest.mark.asyncio
async def test_skip_coding_path():
    factory, _, critique = make_factory(
        ["开场。", "自我介绍一下。", "第一题。", "第二题。", "邀请反问。", "结束语。"],
        [{"strengths_summary": "ok", "dig_point": None},
         {"score": 9.0, "weakness_tags": [], "need_followup": False, "followup_question": None},
         {"score": 9.0, "weakness_tags": [], "need_followup": False, "followup_question": None}],
    )
    context.set_llm_factory(factory)
    try:
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": "interview-skip"}}
        await run_until_pause(graph, initial_state(thread_id="interview-skip"), config)
        await run_until_pause(graph, msg("自我介绍：张三"), config)
        await run_until_pause(graph, msg("答得好"), config)
        await run_until_pause(graph, msg("又答得好"), config)
        snap = await graph.aget_state(config)
        assert set(snap.next) == {"wait_code"}
        # 跳过 → coding 记 0 分弱点，直接收尾
        await run_until_pause(graph, Command(resume={"action": "skip"}), config)
        snap = await graph.aget_state(config)
        assert set(snap.next) == {"wait_closing"}
        coding_entry = [s for s in snap.values["scores"] if s["type"] == "coding"]
        assert coding_entry and coding_entry[0]["score"] == 0.0
        await run_until_pause(graph, Command(resume={"action": "none"}), config)
        snap = await graph.aget_state(config)
        assert snap.values["finished"] is True
    finally:
        context.set_llm_factory(None)


# ---------------- 强制结束路径 ----------------

@pytest.mark.asyncio
async def test_forced_end_skips_remaining():
    """/end：八股中途强制结束 → 跳过反问邀请，直接结束语 + final"""
    factory, _, _ = make_factory(
        ["开场。", "自我介绍一下。", "第一题。", "结束语。"],
        [{"strengths_summary": "ok", "dig_point": None}],
    )
    context.set_llm_factory(factory)
    try:
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": "interview-end"}}
        await run_until_pause(graph, initial_state(thread_id="interview-end"), config)
        await run_until_pause(graph, msg("自我介绍：张三"), config)
        snap = await graph.aget_state(config)
        assert set(snap.next) == {"wait_user"}  # 第一题等待中
        events = await run_until_pause(graph, Command(resume={"action": "end"}), config)
        snap = await graph.aget_state(config)
        assert snap.values["finished"] is True
        assert len(snap.values["scores"]) == 0  # 未评分的题不计分
        assert [n for n, _ in events if n == "final"]
    finally:
        context.set_llm_factory(None)


# ---------------- 评分降级路径（评分失败不中断面试） ----------------

@pytest.mark.asyncio
async def test_critique_degradation():
    class FailingCritique:
        async def ainvoke(self, messages):
            raise RuntimeError("structured output parse error")

    interviewer = ScriptedInterviewer(["开场。", "自我介绍一下。", "第一题。", "第二题。", "邀请。", "结束语。"])

    def factory(kind, schema=None):
        return interviewer if kind == "interviewer" else FailingCritique()

    context.set_llm_factory(factory)
    try:
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": "interview-deg"}}
        await run_until_pause(graph, initial_state(thread_id="interview-deg"), config)
        await run_until_pause(graph, msg("张三"), config)
        await run_until_pause(graph, msg("不知道"), config)
        snap = await graph.aget_state(config)
        # 降级：score=5、无追问 → 不追问直接下一题
        assert snap.values["scores"][0]["score"] == 5.0
        assert snap.values["scores"][0]["degraded"] is True
        assert snap.values["stage"] == "bagu" and snap.values["question_index"] == 2
    finally:
        context.set_llm_factory(None)


# ---------------- 内容护栏：空答钳制 + 追问证据审计 ----------------

@pytest.mark.asyncio
async def test_non_answer_clamped_and_no_followup():
    """空答即使 LLM 给 9 分，也必须钳到 1 分且不追问"""
    factory, _, _ = make_factory(
        ["开场。", "请自我介绍。", "第一题：讲讲 MySQL 索引。", "第二题：讲讲事务隔离级别。", "结束语。"],
        [{"strengths_summary": "ok", "dig_point": None},
         {"score": 9.0, "need_followup": True, "followup_question": "再说说 B+ 树？",
          "followup_source": "question_bank", "trigger_evidence": "不会"},
         {"score": 8.5, "need_followup": False, "followup_question": None}],
    )
    context.set_llm_factory(factory)
    try:
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": "interview-non-answer"}}
        await run_until_pause(graph, initial_state(thread_id="interview-non-answer"), config)
        await run_until_pause(graph, msg("自我介绍：张三"), config)
        await run_until_pause(graph, msg("不会"), config)

        snap = await graph.aget_state(config)
        entry = snap.values["scores"][0]
        assert entry["score"] == 1.0
        assert entry["nonAnswer"] is True
        assert entry["followupSource"] == "none"
        # 不追问，直接进入第二题
        assert snap.values["stage"] == "bagu"
        assert snap.values["question_index"] == 2
        assert snap.values["followup_depth"] == 0

        await run_until_pause(graph, Command(resume={"action": "end"}), config)
        assert (await graph.aget_state(config)).values["finished"] is True
    finally:
        context.set_llm_factory(None)


@pytest.mark.asyncio
async def test_followup_evidence_not_found_is_dropped():
    """追问自报的证据在回答里找不到 → 丢弃追问，进入下一题"""
    factory, _, _ = make_factory(
        ["开场。", "请自我介绍。", "第一题：讲讲 MySQL 索引。", "第二题：讲讲事务隔离级别。", "结束语。"],
        [{"strengths_summary": "ok", "dig_point": None},
         {"score": 5.5, "need_followup": True, "followup_question": "再说说 B+ 树？",
          "followup_source": "free", "trigger_evidence": "你说过叶子节点是链表"},
         {"score": 8.5, "need_followup": False, "followup_question": None}],
    )
    context.set_llm_factory(factory)
    try:
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": "interview-followup-audit"}}
        await run_until_pause(graph, initial_state(thread_id="interview-followup-audit"), config)
        await run_until_pause(graph, msg("自我介绍：张三"), config)
        await run_until_pause(graph, msg("索引就是 B+ 树"), config)

        snap = await graph.aget_state(config)
        entry = snap.values["scores"][0]
        assert entry["score"] == 5.5
        assert entry["evidenceStatus"] == "unverified"
        assert entry["followupSource"] == "none"
        # 追问被丢弃，直接进入第二题
        assert snap.values["stage"] == "bagu"
        assert snap.values["question_index"] == 2

        await run_until_pause(graph, Command(resume={"action": "end"}), config)
        assert (await graph.aget_state(config)).values["finished"] is True
    finally:
        context.set_llm_factory(None)


# ---------------- SSE 桥接（token/stage/error + 双 Agent 隔离） ----------------

def _parse_frames(chunks: list[bytes]) -> list[tuple[str, dict]]:
    frames = []
    for raw in chunks:
        text = raw.decode("utf-8") if isinstance(raw, bytes) else str(raw)
        for block in text.split("\n\n"):
            block = block.strip()
            if not block:
                continue
            event, data = None, {}
            for line in block.split("\n"):
                if line.startswith("event: "):
                    event = line[7:]
                elif line.startswith("data: "):
                    data = json.loads(line[6:])
            if event:
                frames.append((event, data))
    return frames


async def _consume_stream(response) -> list[tuple[str, dict]]:
    return _parse_frames([chunk async for chunk in response.body_iterator])


@pytest.mark.asyncio
async def test_sse_bridge_tokens_and_isolation():
    """interviewer 的 token 外发；critique（结构化）不产生任何外发 token。

    interviewer 用真 BaseChatModel（GenericFakeChatModel）以驱动
    on_chat_model_stream 事件，验证 tags 过滤路径。
    """
    interviewer = GenericFakeChatModel(messages=iter([
        AIMessage(content="大家好，我是老王。"), AIMessage(content="请自我介绍。"),
    ])).with_config(tags=["interviewer"])
    critique_calls = []

    class DictCritique:
        async def ainvoke(self, messages):
            critique_calls.append(messages)
            return {"strengths_summary": "ok", "dig_point": None}

    def factory(kind, schema=None):
        return interviewer if kind == "interviewer" else DictCritique()

    from app.interview.api import _sse_from_graph

    context.set_llm_factory(factory)
    try:
        saver = InMemorySaver()
        graph = build_graph(saver)
        config = {"configurable": {"thread_id": "interview-sse"}}
        resp = await _sse_from_graph(
            graph, config, initial_state(thread_id="interview-sse"),
            byok={}, user_id=None, key_id=None,
        )
        chunks = [c async for c in resp.body_iterator]
        frames = _parse_frames(chunks)

        names = [n for n, _ in frames]
        assert "stage" in names
        assert "token" in names
        assert "message_done" in names
        assert "error" not in names
        tokens = "".join(d.get("content", "") for n, d in frames if n == "token")
        assert tokens == "大家好，我是老王。请自我介绍。"
        # 本段流内未触发评分（评分发生在后续轮次）；token 流只含提问官内容
        snap = await graph.aget_state(config)
        assert set(snap.next) == {"wait_user"}
    finally:
        context.set_llm_factory(None)


@pytest.mark.asyncio
async def test_sse_bridge_llm_error():
    """LLM 失败 → SSE error 事件 code=50100，图停在 checkpoint 可重试"""

    class BrokenInterviewer:
        async def astream(self, messages):
            raise RuntimeError("connection timeout")
            yield  # pragma: no cover

    def factory(kind, schema=None):
        return BrokenInterviewer()

    from app.interview.api import _sse_from_graph

    context.set_llm_factory(factory)
    try:
        graph = build_graph(InMemorySaver())
        config = {"configurable": {"thread_id": "interview-err"}}
        resp = await _sse_from_graph(
            graph, config, initial_state(thread_id="interview-err"),
            byok={}, user_id=None, key_id=None,
        )
        chunks = [c async for c in resp.body_iterator]
        frames = _parse_frames(chunks)
        errors = [d for n, d in frames if n == "error"]
        assert errors and errors[0]["code"] == 50100
        # 图未推进（仍停在最初，未写任何消息）——前端重试可重新触发
        snap = await graph.aget_state(config)
        assert not snap.values.get("messages")
    finally:
        context.set_llm_factory(None)
