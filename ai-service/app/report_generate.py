"""P5 面试报告生成

Kafka 消费 ai.report.generate（interview 生产于 final 事件后）：
1. 从自身 LangGraph Checkpointer 读该 threadId 的 state（scores 与 messages 都在
   图状态里，无需跨服务传数据）
2. resolve_key(userId, AI_INTERVIEW) 拿 BYOK → P5 模板 + InterviewReport 结构化输出
3. HTTP 回调 interview POST /internal/reports 落库 status=1；失败回调 status=2 并告警

失败语义：LLM/业务失败回传 status=2；回调或内部服务瞬时失败抛回
kafka_io 重试，耗尽后进入 DLQ，不会记录日志后提交 offset。
"""
import asyncio
import json
import logging
import re

from json_repair import repair_json
from langchain_core.messages import HumanMessage, SystemMessage

from app import kafka_io
from app.config import settings
from app.internal import (
    KeyResolveError,
    TransientInternalError,
    post_internal_report,
    report_usage,
    resolve_key,
)
from app.interview import guards, prompts
from app.interview.graph import get_graph
from app.llm_output import as_dict, as_list, as_text, as_text_list
from app.llm import get_chat_model, usage_of
from app.prompt_safety import contains_injection_marker
from app.scoring_audit import apply_score_audit

logger = logging.getLogger("ai-service.report_generate")

# 兼容旧模型可能返回的四维分数；最终值由 scoring_audit 确定性覆盖
DIMENSION_KEYS = ("basics", "depth", "coding", "expression")

REPORT_MAX_TOKENS = 4096  # 2048 是按非推理模型校准；deepseek-v4-flash 输出含 reasoning token 会挤占预算导致 JSON 截断，翻倍留余量
ANSWER_EXCERPT = 400  # 单条回答节选长度
TRANSCRIPT_MAX_CHARS = 6000  # 对话节选总长上限（防爆 prompt）


class ReportGenerateError(Exception):
    """报告生成失败（checkpointer 缺失 / Key 无效 / LLM 或解析失败）"""


# ---------------- state → P5 素材 ----------------

def _text(m) -> str:
    c = getattr(m, "content", "")
    return c if isinstance(c, str) else str(c)


def build_scores_detail(scores: list[dict]) -> str:
    """评分明细 → P5 的 scores_detail 文本"""
    if not scores:
        return "（本场无评分记录——候选人可能未作答即结束）"
    parts = []
    for i, s in enumerate(scores, 1):
        kind = "编码题" if s.get("type") == "coding" else f"第{i}题"
        weak = "、".join(s.get("weaknessTags") or []) or "无"
        skipped = "（跳过未作答）" if s.get("skipped") else ""
        parts.append(f'{kind}"{s.get("title") or "未命名"}" {s.get("score", 0)}分 弱点:{weak}{skipped}')
    return "; ".join(parts)


def build_transcript_digest(messages: list) -> str:
    """对话节选（首尾各1条 + 每题候选人的完整回答）"""
    if not messages:
        return "（无对话记录）"
    head = f"[面试官] {_text(messages[0])[:200]}"
    tail = f"[面试官] {_text(messages[-1])[:200]}" if len(messages) > 1 else ""
    lines: list[str] = [head]
    reserved = len(head) + (len(tail) + 1 if tail else 0)
    budget = max(0, TRANSCRIPT_MAX_CHARS - reserved)
    human_texts = [_text(m) for m in messages if getattr(m, "type", "") == "human"]
    for t in human_texts:
        if budget <= 0:
            break
        prefix = "[候选人] "
        available = max(0, budget - len(prefix) - 1)
        excerpt = t[:min(ANSWER_EXCERPT, available)]
        if not excerpt:
            break
        line = prefix + excerpt
        lines.append(line)
        budget -= len(line) + 1
    if tail:
        lines.append(tail)
    return "\n".join(lines)[:TRANSCRIPT_MAX_CHARS]


def _optional_score(value) -> int | None:
    """兼容旧模型返回的分数字段；非法或缺失时交给确定性审计。"""
    try:
        return max(0, min(100, int(round(float(value)))))
    except (TypeError, ValueError):
        return None


# ---------------- 解析（容忍围栏与前后杂文，同 quiz_evaluate 风格） ----------------

def parse_report(content: str) -> dict:
    text = content.strip()
    if text.startswith("```"):
        text = re.sub(r"^```[a-zA-Z]*\s*|\s*```$", "", text)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise ReportGenerateError("LLM 输出不含 JSON")
    fragment = text[start:end + 1]
    try:
        data = json.loads(fragment)
    except json.JSONDecodeError:
        # deepseek-v4-flash 会在字符串值里输出未转义英文双引号（json_object 模式也不保证），
        # json.loads 失败时用 json_repair 修复兜底
        try:
            data = repair_json(fragment, return_objects=True)
        except Exception as e:  # noqa: BLE001 - 修复也失败才报错
            logger.warning("report parse failed, raw=%r", content[:500])
            raise ReportGenerateError("LLM 输出 JSON 解析失败") from e
        if not isinstance(data, dict):
            logger.warning("report parse failed (repaired non-dict), raw=%r", content[:500])
            raise ReportGenerateError("LLM 输出 JSON 解析失败")
    if not isinstance(data, dict):
        raise ReportGenerateError("LLM 输出顶层必须是 JSON 对象")

    overall = _optional_score(data.get("overall_score"))
    dims_raw = as_dict(data.get("dimension_scores"))
    dims = {}
    for k in DIMENSION_KEYS:
        value = _optional_score(dims_raw.get(k))
        if value is not None:
            dims[k] = value

    weaknesses = []
    for w in as_list(data.get("weaknesses")):
        if isinstance(w, dict) and (w.get("kp") or w.get("desc")):
            weaknesses.append({"kp": as_text(w.get("kp")), "desc": as_text(w.get("desc"))[:200]})
        elif isinstance(w, str):
            weaknesses.append({"kp": "", "desc": w[:200]})
    if not weaknesses:
        weaknesses.append({"kp": "综合", "desc": "本场面试未暴露明显短板"})

    reviews = []
    for q in as_list(data.get("question_reviews")):
        if isinstance(q, dict):
            reviews.append({
                "title": as_text(q.get("title"))[:200],
                "score": q.get("score"),
                "oneLineComment": as_text(
                    q.get("one_line_comment") or q.get("oneLineComment")
                )[:200],
                "referenceAnswerLink": q.get("reference_answer_link") or q.get("referenceAnswerLink"),
            })

    report = {
        "summary": as_text(data.get("summary"))[:600],
        "strengths": as_text_list(data.get("strengths"), limit=10, max_chars=200),
        "weaknesses": weaknesses[:10],
        "suggestions": as_text_list(data.get("suggestions"), limit=5, max_chars=300),
        "questionReviews": reviews[:20],
    }
    if overall is not None:
        report["overallScore"] = overall
    if dims:
        report["dimensionScores"] = dims
    return report


# ---------------- 生成主流程 ----------------

async def generate_report(user_id: int, thread_id: str) -> dict:
    """读 checkpointer → P5 生成 → 结构化报告 dict（camelCase，回调载荷字段）"""
    graph = await get_graph()  # 惰性重试后仍不可用则 RuntimeError，由调用方兜底
    config = {"configurable": {"thread_id": thread_id}}
    values = None
    # final 在 finalize 节点发出；这里再短等一次 checkpoint 收敛，防跨服务投递乱序。
    for attempt in range(21):
        snapshot = await graph.aget_state(config)
        if snapshot.values:
            owner = str(snapshot.values.get("user_id") or "")
            if owner != str(user_id):
                raise ReportGenerateError("报告用户与会话用户不一致")
            if snapshot.values.get("finished"):
                values = snapshot.values
                break
        if attempt < 20:
            await asyncio.sleep(0.1)
    if values is None:
        raise ReportGenerateError(f"面试 checkpoint 未完成或不存在: {thread_id}")

    scores_detail = build_scores_detail(values.get("scores") or [])
    transcript = build_transcript_digest(values.get("messages") or [])
    user_prompt = prompts.render_report(
        position_type=values.get("position_type") or "backend",
        difficulty=int(values.get("difficulty") or 2),
        scores_detail=scores_detail,
        transcript_digest=transcript,
    )
    answers = [
        _text(m) for m in (values.get("messages") or [])
        if getattr(m, "type", "") == "human"
    ]
    injection_hits = sum(contains_injection_marker(answer) for answer in answers)
    if injection_hits:
        logger.warning(
            "prompt injection marker detected, stage=report_generate, hits=%s, action=guarded",
            injection_hits,
        )

    key = await resolve_key(user_id, usage="AI_INTERVIEW")
    model = get_chat_model(key, temperature=0.2, max_tokens=REPORT_MAX_TOKENS)
    try:
        resp = await model.ainvoke([
            SystemMessage(content=prompts.P5_REPORT_SYSTEM),
            HumanMessage(content=user_prompt),
        ])
    except Exception as e:  # noqa: BLE001 - 失败原因需回传 status=2
        logger.warning("report llm failed: %s %s", type(e).__name__, str(e)[:200])
        raise ReportGenerateError(f"LLM 调用失败: {type(e).__name__}") from e

    if key.get("keyId") is not None:
        token_in, token_out = usage_of(resp)
        if token_in or token_out:
            await report_usage(user_id, key["keyId"], token_in, token_out)

    try:
        report = parse_report(getattr(resp, "content", "") or "")
        # 证据校验用完整作答，不用 P5 prompt 里的节选
        report, guard_stats = guards.apply_report_guards(report, answers)
    except ReportGenerateError:
        raise
    except (AttributeError, KeyError, TypeError, ValueError) as e:
        logger.warning("report output normalization failed: %s", type(e).__name__)
        raise ReportGenerateError("LLM 输出字段结构非法") from e
    # 总分/维度分/逐题分由结构化评分确定性复算，报告模型只负责文字叙述。
    report, score_audit = apply_score_audit(report, values.get("scores") or [])
    if any(guard_stats.values()):
        logger.info("report guards thread=%s stats=%s", thread_id, guard_stats)
    logger.info(
        "report score audit thread=%s overall=%s weightedMean=%s questions=%s",
        thread_id, score_audit["overallScore"],
        score_audit["weightedMean10"], score_audit["questionCount"],
    )
    return report


# ---------------- Kafka handler ----------------

async def handle_report_generate(req: dict) -> None:
    """消费 ai.report.generate：生成 → 回调落库；失败由 Kafka 重试/DLQ 兜底"""
    session_id = req.get("sessionId")
    user_id = req.get("userId")
    thread_id = req.get("threadId") or (f"interview-{session_id}" if session_id is not None else None)
    if session_id is None or user_id is None:
        raise ValueError("ai.report.generate missing sessionId/userId")

    try:
        report = await generate_report(user_id, thread_id)
        payload = {"sessionId": session_id, "userId": user_id, "status": 1, **report}
        logger.info("report generated, sessionId=%s overall=%s dims=%s",
                    session_id, report["overallScore"], report["dimensionScores"])
    except TransientInternalError:
        # 内部配置服务瞬时故障：抛回框架重试/DLQ，不生成“失败报告”把它永久吞掉。
        raise
    except (KeyResolveError, ReportGenerateError, RuntimeError) as e:
        # RuntimeError：面试图未初始化（Redis 不可用）；其余为生成链路失败
        logger.warning("report generate failed, sessionId=%s error=%s", session_id, e)
        payload = {"sessionId": session_id, "userId": user_id, "status": 2,
                   "error": str(e)[:200]}

    # 回调失败必须抛回 Kafka 框架；否则 offset 会前移，报告永久停留在“生成中”。
    await post_internal_report(payload)


kafka_io.register(settings.topic_report_generate, handle_report_generate)
