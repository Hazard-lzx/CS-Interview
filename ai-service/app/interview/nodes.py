"""LangGraph 面试官图节点与纯代码路由

设计要点：
- 「提问 → 等回答」拆成 ask 节点 + wait 节点：interrupt() 恢复时节点整体重跑，
  拆分后重跑的只有不含 LLM 调用的 wait 节点，避免 ask 重复调 LLM / 重复吐 token。
- 路由全部是确定性 Python：route_after_wait / route_after_critique /
  route_to_next / route_after_code，LLM 节点只做「表达」与「评估」。
- 评分官经 tags=critique 隔离不外发；critique_code 的点评正文例外地由提问官
  标签流式输出（04 节点表：critique_code 流式点评后进入 next_route）。
"""
import json
import logging
from datetime import datetime, timezone
from types import SimpleNamespace

from langchain_core.callbacks import adispatch_custom_event
from langchain_core.exceptions import OutputParserException
from langchain_core.messages import AIMessage, HumanMessage, SystemMessage
from langgraph.types import interrupt
from json_repair import repair_json

from app import prompt_safety
from app.interview import context, guards, prompts
from app.interview.state import CodingScore, Critique, SelfIntroCritique

logger = logging.getLogger("ai-service.interview.nodes")


class InterviewLLMError(RuntimeError):
    """面试链路 LLM 调用失败（重试后仍失败；SSE error 事件 code=50100 的来源）"""


SCORING_OUTPUT_CONTRACT = (
    "必须只输出一个 JSON 对象，不要输出 Markdown、代码块或解释。"
    "输出必须是评分结果实例，禁止输出 Schema 本身。"
    "score 必须是 0-10 的数字（例如 7.5），不能是 "
    '{"type":"number"}、{"value":7.5} 或 {"properties":...} 包装。'
    "字段契约如下："
)


# ---------------- 内部助手 ----------------

async def _emit(name: str, data: dict) -> None:
    """节点内自定义事件（SSE 桥接层经 on_custom_event 透传）。

    非流式上下文（单测直接 ainvoke、无 callback handler）时静默忽略。
    """
    try:
        await adispatch_custom_event(name, data)
    except Exception:  # noqa: BLE001
        pass


def _dump(result):
    """结构化输出统一转 dict（真实链路返回 pydantic，mock 可能直接给 dict）"""
    if result is None:
        return None
    if hasattr(result, "model_dump"):
        return result.model_dump()
    if isinstance(result, dict):
        return dict(result)
    return dict(result)


def _repair_structured_output(exc: Exception, schema):
    """兼容模型返回字段正确但 JSON 不完整/多包一层 properties 的情况。"""
    if not isinstance(exc, OutputParserException):
        return None
    raw = getattr(exc, "llm_output", None)
    if not isinstance(raw, str) or not raw.strip():
        return None
    text = raw.strip()
    start = text.find("{")
    if start >= 0:
        text = text[start:]
    try:
        data = repair_json(text, return_objects=True)
    except Exception:  # noqa: BLE001 - 修复失败仍走原降级路径
        return None
    if not isinstance(data, dict):
        return None
    if isinstance(data.get("properties"), dict):
        data = data["properties"]

    def unwrap_scalar(value):
        if isinstance(value, dict) and "value" in value:
            return value["value"]
        return value

    data = {key: unwrap_scalar(value) for key, value in data.items()}
    dimensions = data.get("dimensions")
    if isinstance(dimensions, dict):
        data["dimensions"] = {
            key: unwrap_scalar(value) for key, value in dimensions.items()
        }
    for field in ("weakness_tags", "key_points_missed"):
        value = data.get(field)
        if isinstance(value, str):
            data[field] = [value]
        elif isinstance(value, list):
            normalized = []
            for item in value:
                item = unwrap_scalar(item)
                if isinstance(item, dict):
                    item = item.get("value") or item.get("type") or item.get("name")
                if item is not None and str(item).strip():
                    normalized.append(str(item).strip())
            data[field] = normalized
    try:
        return schema.model_validate(data)
    except Exception:  # noqa: BLE001 - 字段/Schema 不匹配时不误放行
        return None


def _last_human_text(state: dict) -> str:
    """最近一条用户消息文本（评分对象）"""
    for m in reversed(state.get("messages") or []):
        if getattr(m, "type", "") == "human":
            c = getattr(m, "content", "")
            return c if isinstance(c, str) else str(c)
    return ""


def _asked_texts(state: dict) -> list[str]:
    """已问过的面试官发言 + 当前题目标题，供追问去重。"""
    texts: list[str] = []
    for m in state.get("messages") or []:
        if getattr(m, "type", "") == "ai":
            content = getattr(m, "content", "")
            if isinstance(content, str) and content.strip():
                texts.append(content)
    current = state.get("current_question") or {}
    if current.get("title"):
        texts.append(str(current["title"]))
    return texts[-12:]


async def _stream_interviewer(state: dict, user_prompt: str) -> str:
    """提问官流式调用：P1 人设 System + 历史 + 阶段模板，返回完整文本。

    超时/失败重试 1 次；已外发过 token 则不重试（防重复），直接抛
    InterviewLLMError —— 图停在当前 checkpoint，前端「重试」重新触发即可。
    """
    llm = context.interviewer_llm()
    messages = [
        SystemMessage(
            prompts.render_persona(state) + "\n\n" + prompts.INJECTION_GUARD
        ),
        *(state.get("messages") or []),
        HumanMessage(user_prompt),
    ]
    last_err: Exception | None = None
    for attempt in range(2):
        parts: list[str] = []
        try:
            async for chunk in llm.astream(messages):
                c = getattr(chunk, "content", "")
                if isinstance(c, str) and c:
                    parts.append(c)
            return "".join(parts)
        except Exception as e:  # noqa: BLE001
            last_err = e
            if parts:
                break  # 已外发部分 token，重试会造成重复
            logger.warning("interviewer stream attempt %s failed: %s", attempt + 1, type(e).__name__)
    raise InterviewLLMError(f"interviewer LLM 调用失败: {type(last_err).__name__}") from last_err


async def _critique(schema, system_prompt: str, user_prompt: str):
    """评分官结构化调用；失败降级返回 None（调用方兜底，面试绝不中断）。

    with_structured_output 自带解析重试；此处再兜一层（Key 无效/超时等）。
    """
    llm = context.critique_llm(schema)
    schema_json = json.dumps(schema.model_json_schema(), ensure_ascii=False)
    structured_system_prompt = (
        f"{system_prompt}\n\n{prompts.INJECTION_GUARD}"
        f"\n\n{SCORING_OUTPUT_CONTRACT}\n{schema_json}"
    )
    try:
        return await llm.ainvoke([SystemMessage(structured_system_prompt), HumanMessage(user_prompt)])
    except Exception as e:  # noqa: BLE001
        repaired = _repair_structured_output(e, schema)
        if repaired is not None:
            logger.warning("critique parsed via repaired JSON fallback")
            return repaired
        logger.warning("critique failed, degrade: %s %s", type(e).__name__, str(e)[:200])
        return None


# ---------------- 节点：开场与自我介绍 ----------------

async def open_node(state: dict) -> dict:
    """open：流式输出开场白（岗位/难度感知）"""
    total = int(state.get("question_count") or 0)
    await _emit("stage", {"stage": "open", "index": 0, "total": total})
    text = await _stream_interviewer(state, prompts.render_open(state))
    return {"messages": [AIMessage(text)], "stage": "open"}


async def self_intro_ask(state: dict) -> dict:
    """self_intro：要求自我介绍，随后 wait_user 等待提交"""
    total = int(state.get("question_count") or 0)
    await _emit("stage", {"stage": "self_intro", "index": 0, "total": total})
    text = await _stream_interviewer(state, prompts.P2_SELF_INTRO_ASK)
    return {"messages": [AIMessage(text)], "stage": "self_intro"}


def wait_user(state: dict) -> dict:
    """wait：等待用户发言（自我介绍 / 八股回答 / 追问回答共用）。

    resume 载荷：{"action": "message", "content": str, "requestId": str}
    或 {"action": "end"}。requestId 持久化到 checkpoint，供单实例重启恢复时判重。
    """
    reply = interrupt({"reason": "message", "stage": state.get("stage")})
    if reply.get("action") == "end":
        return {"end_requested": True, "duplicate_message": False}
    content = (reply.get("content") or "").strip() or "（沉默）"
    request_id = str(reply.get("requestId") or "").strip()
    processed = {
        str(item) for item in (state.get("processed_message_ids") or [])
        if str(item)
    }
    if request_id and request_id in processed:
        logger.info("duplicate message ignored in graph, requestId=%s", request_id)
        return {"duplicate_message": True}
    result = {"messages": [HumanMessage(content)], "duplicate_message": False}
    if request_id:
        recent = [
            str(item) for item in (state.get("processed_message_ids") or [])
            if str(item) and str(item) != request_id
        ]
        result["processed_message_ids"] = [*recent, request_id][-50:]
    return result


async def duplicate_message(state: dict) -> dict:
    """重复 requestId 的 no-op 节点：不写消息、不评分，只补回合结束事件。"""
    await _emit("message_done", {"tokenIn": 0, "tokenOut": 0, "duplicate": True})
    return {}


async def critique_self_intro(state: dict) -> dict:
    """critique_self_intro：轻量评估（不计分），提取 1 个可深挖点给首题"""
    answer = _last_human_text(state)
    if prompt_safety.contains_injection_marker(answer):
        logger.warning("prompt injection marker detected, stage=self_intro, action=guarded")
    system, user = prompts.render_self_intro_critique(state, answer)
    result = await _critique(SelfIntroCritique, system, user)
    if result is None:
        return {}
    d = _dump(result)
    return {"critique": d, "dig_point": d.get("dig_point")}


# ---------------- 节点：八股问答循环 ----------------

async def bagu_ask(state: dict) -> dict:
    """bagu_ask：从预组卷队列取题，自然过渡 + 口语化转述。

    出题权在 Java 侧；唯一例外：interview_type=project
    时基于简历项目亮点由 P11 实时生成深挖问题（虚拟题目队列）。
    """
    queue = list(state.get("question_queue") or [])
    if not queue:  # 防御：条件边保证非空才会进来
        logger.warning("bagu_ask reached with empty queue")
        return {"stage": "bagu"}
    item = queue[0]
    index = int(state.get("question_index") or 0) + 1
    total = int(state.get("question_count") or len(queue))
    await _emit("stage", {"stage": "bagu", "index": index, "total": total})

    extra: dict = {}
    if state.get("interview_type") == "project":
        summary = f"项目「{item.get('projectName') or '未命名项目'}」的亮点: {item.get('title')}"
        covered = "、".join(state.get("covered_highlights") or []) or "（尚未深挖任何亮点）"
        prompt = prompts.render(prompts.P11_PROJECT_DIVE, project_summary=summary, covered_highlights=covered)
        extra = {"covered_highlights": [*(state.get("covered_highlights") or []), item.get("title")]}
    else:
        kp = prompts.question_knowledge_points(item)
        prompt = prompts.render(
            prompts.P2_2_BAGU_ASK,
            question_title=item.get("title") or "（题目缺失）",
            kp_names=kp or "（未关联知识点）",
        )
        if index == 1 and state.get("dig_point"):
            prompt += f"\n\n（背景: 候选人自我介绍提到「{state['dig_point']}」, 过渡语可自然衔接）"

    text = await _stream_interviewer(state, prompt)
    return {
        "messages": [AIMessage(text)],
        "question_queue": queue[1:],
        "current_question": item,
        "question_index": index,
        "followup_depth": 0,
        "stage": "bagu",
        **extra,
    }


async def critique_answer(state: dict) -> dict:
    """critique_answer：结构化评分 + 追问建议 + 弱点标签（P3），累积进 scores

    落库前统一过内容护栏：
    - 非作答钳到 1 分且不追问
    - 追问证据校验/去重（evidence_not_found / duplicate 时丢弃追问）
    """
    question = state.get("current_question") or {}
    answer = _last_human_text(state)
    if prompt_safety.contains_injection_marker(answer):
        logger.warning("prompt injection marker detected, stage=critique, action=guarded")
    system, user = prompts.render_critique(state, question, answer)
    result = await _critique(Critique, system, user)
    non_answer = False
    if result is None:
        # 降级：score=5、无追问，面试绝不因评分失败中断
        critique = {
            "score": 5.0, "dimensions": {}, "weakness_tags": [], "need_followup": False,
            "followup_question": None, "key_points_missed": [], "degraded": True,
            "followup_source": "none", "trigger_evidence": "", "evidence_status": "none",
        }
    else:
        critique = _dump(result)
        critique.setdefault("score", 5.0)
        critique.setdefault("dimensions", {})
        critique.setdefault("weakness_tags", [])
        critique.setdefault("key_points_missed", [])
        critique["degraded"] = False
        critique["score"], non_answer = guards.clamp_interview_score(critique.get("score"), answer)

        audit = guards.audit_followup(
            critique.get("followup_question"),
            critique.get("followup_source"),
            critique.get("trigger_evidence"),
            answer,
            _asked_texts(state),
        )
        critique["followup_question"] = audit["followup_question"] or None
        critique["followup_source"] = audit["source"]
        critique["evidence_status"] = audit["evidence_status"]
        # 规则兜底：非作答不追问；score<7 且确有追问问题才追问
        critique["need_followup"] = bool(
            not non_answer and critique["score"] < 7 and critique["followup_question"]
        )
        if non_answer:
            # 空答不追问：即使证据命中，也必须清掉追问问题（路由只看 score+question）
            critique["followup_question"] = None
            critique["followup_source"] = "none"
            critique["weakness_tags"] = critique.get("weakness_tags") or ["未作答"]
        if non_answer or audit["reason"] in {"duplicate", "evidence_not_found"}:
            logger.info(
                "guard session=%s non_answer=%s followup=%s evidence=%s score=%s",
                state.get("session_id"), non_answer, audit["reason"],
                audit["evidence_status"], critique["score"],
            )

    entry = {
        "questionId": question.get("questionId"),
        "title": question.get("title"),
        "type": "bagu",
        "score": critique["score"],
        "dimensions": critique.get("dimensions") or {},
        "weaknessTags": critique.get("weakness_tags") or [],
        "keyPointsMissed": critique.get("key_points_missed") or [],
        "followupDepth": int(state.get("followup_depth") or 0),
        "degraded": bool(critique.get("degraded")),
        "followupSource": critique.get("followup_source") or "none",
        "triggerEvidence": critique.get("trigger_evidence") or "",
        "evidenceStatus": critique.get("evidence_status") or "none",
        "nonAnswer": non_answer,
        "rubricVersion": prompts.RUBRIC_VERSION,
        "scoringTemperature": 0.0,
        "modelName": context.current_model_name(),
    }
    return {"critique": critique, "scores": [*(state.get("scores") or []), entry]}


async def followup_ask(state: dict) -> dict:
    """followup_ask：基于回答漏洞追问（更深/换角度），深度 +1"""
    critique = state.get("critique") or {}
    weakness = "；".join(critique.get("weakness_tags") or []) or "回答深度不足"
    prompt = prompts.render(
        prompts.P2_3_FOLLOWUP,
        score=critique.get("score", 0),
        weakness_summary=weakness,
        followup_question=critique.get("followup_question") or "请就这个回答再深入谈谈",
    )
    text = await _stream_interviewer(state, prompt)
    return {
        "messages": [AIMessage(text)],
        "followup_depth": int(state.get("followup_depth") or 0) + 1,
        "stage": "followup",
    }


# ---------------- 节点：算法手撕环节 ----------------

def _coding_payload(state: dict) -> dict:
    """interrupt 载荷（interrupt 事件结构）"""
    cq = state.get("coding_question") or {}
    return {
        "reason": "coding",
        "questionId": cq.get("questionId"),
        "title": cq.get("title"),
        "timeLimitMs": cq.get("timeLimitMs", 2000),
        "memLimitKb": cq.get("memLimitKb", 262144),
        "languages": cq.get("languages") or ["java", "python3", "javascript"],
    }


async def coding_ask(state: dict) -> dict:
    """coding_ask：引入算法题 + 完整陈述约束 → 先发 interrupt 事件再由 wait_code 暂停。

    interrupt 事件在 coding_ask 内主动发（流内可见），wait_code 的 interrupt()
    暂停后凭 /state 也能取到同一载荷（断线重连恢复 Monaco 用）。
    """
    total = int(state.get("question_count") or 0)
    index = int(state.get("question_index") or 0) + 1
    await _emit("stage", {"stage": "coding", "index": index, "total": total})
    cq = state.get("coding_question") or {}
    prompt = prompts.render(
        prompts.P2_4_CODING_ASK,
        question_title=cq.get("title") or "（题目缺失）",
        question_content=cq.get("content") or cq.get("description") or "（无描述）",
        sample_cases=cq.get("sampleCases") or cq.get("examples") or "（无示例）",
        languages=", ".join(cq.get("languages") or ["java", "python3", "javascript"]),
        time_limit_ms=cq.get("timeLimitMs", 2000),
        mem_limit_mb=cq.get("memLimitKb", 262144) // 1024,
    )
    text = await _stream_interviewer(state, prompt)
    await _emit("interrupt", _coding_payload(state))
    return {"messages": [AIMessage(text)], "stage": "coding"}


def wait_code(state: dict) -> dict:
    """wait：interrupt 暂停，等待判题结果回填。

    resume 载荷：{"action": "submit", "judgeResult": {...}} / {"action": "skip"} / {"action": "end"}。
    """
    result = interrupt(_coding_payload(state))
    action = result.get("action")
    if action == "end":
        return {"end_requested": True}
    if action == "skip":
        # 跳过记 0 分 + 弱点标签（进报告画像），不调用 LLM 点评
        cq = state.get("coding_question") or {}
        entry = {
            "questionId": cq.get("questionId"), "title": cq.get("title"), "type": "coding",
            "score": 0.0, "weaknessTags": ["未作答:算法题"], "skipped": True, "degraded": False,
            "rubricVersion": prompts.RUBRIC_VERSION, "scoringTemperature": 0.0,
            "modelName": context.current_model_name(),
        }
        return {
            "coding_done": True,
            "judge_result": {"skipped": True},
            "scores": [*(state.get("scores") or []), entry],
        }
    return {"coding_done": True, "judge_result": result.get("judgeResult") or {}}


def _judge_summary(jr: dict) -> str:
    """判题结果 → P4 的 judge_summary 文本（如 "AC(10/10用例, 38ms, 18MB)"）"""
    if jr.get("skipped"):
        return "候选人选择跳过本题"
    parts = [str(jr.get("result") or jr.get("status") or "UNKNOWN")]
    if jr.get("totalCases") is not None:
        parts.append(f"{jr.get('passedCases', 0)}/{jr['totalCases']}用例")
    if jr.get("timeMs") is not None:
        parts.append(f"{jr['timeMs']}ms")
    if jr.get("memoryKb"):
        parts.append(f"{round(jr['memoryKb'] / 1024)}MB")
    if jr.get("error"):
        parts.append(f"错误信息: {str(jr['error'])[:300]}")
    return "(" + ", ".join(parts) + ")"


async def critique_code(state: dict) -> dict:
    """critique_code：复杂度分析 + 边界点评 + 引导优化方向（不直接给答案）。

    P4 拆两步实现（结构化输出无法同时流式）：点评正文由提问官标签流式外发；
    score/weakness_tags 再走一次 critique 标签的小型结构化调用。
    judgeResult 中应含 code/language 字段（由 interview-service 组装）；缺失则仅
    依据判题结果点评（对应沙箱 SE 场景）。
    """
    cq = state.get("coding_question") or {}
    jr = state.get("judge_result") or {}
    if prompt_safety.contains_injection_marker(jr.get("code")):
        logger.warning("prompt injection marker detected, stage=coding, action=guarded")
    summary = _judge_summary(jr)
    prompt = prompts.render_code_critique(
        cq, summary, jr.get("language") or "java", jr.get("code") or "",
    )
    text = await _stream_interviewer(state, prompt)

    result = await _critique(
        CodingScore,
        prompts.P4_SCORE_SYSTEM,
        prompts.render_code_score(summary, text),
    )
    if result is None:
        score, weakness_tags = 5.0, []
    else:
        d = _dump(result)
        score, weakness_tags = d.get("score", 5.0), d.get("weakness_tags") or []
    score = guards.clamp_coding_score(score, jr)

    entry = {
        "questionId": cq.get("questionId"),
        "title": cq.get("title"),
        "type": "coding",
        "score": score,
        "weaknessTags": weakness_tags,
        "degraded": result is None,
        "judgeVerdict": str(jr.get("result") or jr.get("status") or ""),
        "rubricVersion": prompts.RUBRIC_VERSION,
        "scoringTemperature": 0.0,
        "modelName": context.current_model_name(),
    }
    return {"messages": [AIMessage(text)], "scores": [*(state.get("scores") or []), entry]}


# ---------------- 节点：收尾 ----------------

async def closing_invite(state: dict) -> dict:
    """closing：反问邀请（自然完成路径；/end 强制结束跳过本节点）"""
    total = int(state.get("question_count") or 0)
    await _emit("stage", {"stage": "closing", "index": total, "total": total})
    text = await _stream_interviewer(state, prompts.P2_5A_CLOSING_INVITE)
    return {"messages": [AIMessage(text)], "stage": "closing"}


def wait_closing(state: dict) -> dict:
    """wait：等待候选人反问（1 轮）。

    resume 载荷：{"action": "message", "content": str} / {"action": "none"} / {"action": "end"}。
    """
    reply = interrupt({"reason": "closing_question"})
    if reply.get("action") == "end":
        return {"end_requested": True}
    content = (reply.get("content") or "").strip()
    if reply.get("action") == "none" or not content:
        return {"closing_question": None}
    return {"closing_question": content, "messages": [HumanMessage(content)]}


async def closing_answer(state: dict) -> dict:
    """closing_answer：回答反问（若有）→ 结束语 → 提交 finished 状态。"""
    texts = []
    question = state.get("closing_question")
    if question:
        prompt = prompts.render(prompts.P2_5B_CLOSING_ANSWER, question=question)
        texts.append(await _stream_interviewer(state, prompt))
    texts.append(await _stream_interviewer(state, prompts.P2_5C_CLOSING_FAREWELL))
    ended_at = datetime.now(timezone.utc).isoformat()
    return {
        "messages": [AIMessage(t) for t in texts if t],
        "finished": True,
        "stage": "closing",
        "ended_at": ended_at,
    }


async def finalize(state: dict) -> dict:
    """在 finished/messages 已进入 checkpoint 后发出 final，避免报告过早读取。"""
    await _emit("final", {
        "endedAt": state.get("ended_at"),
        "reportStatus": "GENERATING",
    })
    return {}


# ---------------- 纯代码路由（表驱动测试覆盖） ----------------

def route_to_next(state: dict) -> str:
    """next_route 路由：还有八股题 → bagu_ask；到算法题 → coding_ask；题目用尽 → 收尾"""
    if state.get("question_queue"):
        return "bagu_ask"
    if state.get("coding_enabled") and state.get("coding_question") and not state.get("coding_done"):
        return "coding_ask"
    return "closing_invite"


def route_after_critique(state: dict) -> str:
    """追问判定：score<7 且 followup_depth<followup_max 且确有追问问题（纯代码，非 LLM）"""
    critique = state.get("critique") or {}
    score = critique.get("score", 10)
    depth = int(state.get("followup_depth") or 0)
    depth_max = int(state.get("followup_max") or 2)
    if score < 7 and depth < depth_max and critique.get("followup_question"):
        return "followup_ask"
    return route_to_next(state)


def route_after_wait(state: dict) -> str:
    """用户发言后路由：强制结束 → 收尾；自我介绍阶段 → 暖场评分；其余 → 八股评分"""
    if state.get("duplicate_message"):
        return "duplicate_message"
    if state.get("end_requested"):
        return "closing_answer"
    if state.get("stage") == "self_intro":
        return "critique_self_intro"
    return "critique_answer"


def route_after_code(state: dict) -> str:
    """判题回填后路由：强制结束 → 收尾；跳过 → 下一题；提交 → 代码点评"""
    if state.get("end_requested"):
        return "closing_answer"
    jr = state.get("judge_result") or {}
    if not jr.get("skipped"):
        return "critique_code"
    return route_to_next(state)


# mock/测试便利：SimpleNamespace 重导出（部分测试用它构造假 chunk）
__all__ = [
    "InterviewLLMError", "open_node", "self_intro_ask", "wait_user", "duplicate_message",
    "critique_self_intro",
    "bagu_ask", "critique_answer", "followup_ask", "coding_ask", "wait_code", "critique_code",
    "closing_invite", "wait_closing", "closing_answer",
    "finalize",
    "route_to_next", "route_after_critique", "route_after_wait", "route_after_code",
    "SimpleNamespace",
]
