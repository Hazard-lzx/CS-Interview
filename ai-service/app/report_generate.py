"""P5 面试报告生成（M7 m7-4）—— docs/05-Prompt体系设计.md §5

Kafka 消费 ai.report.generate（interview 生产于 final 事件后）：
1. 从自身 LangGraph Checkpointer 读该 threadId 的 state（scores 与 messages 都在
   图状态里，无需跨服务传数据）
2. resolve_key(userId, AI_INTERVIEW) 拿 BYOK → P5 模板 + InterviewReport 结构化输出
3. HTTP 回调 interview POST /internal/reports 落库 status=1；失败回调 status=2 并告警

失败语义（M7 上下文包 §3.3 / §5.9）：try-catch 全包，不无限重试，毒丸跳过；
回调本身失败仅告警——报告停留「生成中」，前端轮询提示稍后。
"""
import json
import logging
import re

from json_repair import repair_json
from langchain_core.messages import HumanMessage, SystemMessage

from app import kafka_io, settings
from app.internal import KeyResolveError, post_internal_report, report_usage, resolve_key
from app.interview import prompts
from app.interview.graph import get_graph
from app.llm import get_chat_model, usage_of

logger = logging.getLogger("ai-service.report_generate")

# 结构化输出四维（与 Java 侧 interview_report.dimension_scores 契约一致）
DIMENSION_KEYS = ("basics", "depth", "coding", "expression")

REPORT_MAX_TOKENS = 4096  # 05 §0 定的 2048 是按非推理模型校准；deepseek-v4-flash 输出含 reasoning token 会挤占预算导致 JSON 截断，翻倍留余量
ANSWER_EXCERPT = 400  # 单条回答节选长度
TRANSCRIPT_MAX_CHARS = 6000  # 对话节选总长上限（防爆 prompt）


class ReportGenerateError(Exception):
    """报告生成失败（checkpointer 缺失 / Key 无效 / LLM 或解析失败）"""


# ---------------- state → P5 素材 ----------------

def _text(m) -> str:
    c = getattr(m, "content", "")
    return c if isinstance(c, str) else str(c)


def build_scores_detail(scores: list[dict]) -> str:
    """评分明细 → P5 的 scores_detail 文本（05 §5 示例形态）"""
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
    """对话节选（05 §5：首尾各1条 + 每题候选人的完整回答）"""
    if not messages:
        return "（无对话记录）"
    lines: list[str] = []
    # 首条（开场白）
    lines.append(f"[面试官] {_text(messages[0])[:200]}")

    budget = TRANSCRIPT_MAX_CHARS
    human_texts = [_text(m) for m in messages if getattr(m, "type", "") == "human"]
    for t in human_texts:
        excerpt = t[:ANSWER_EXCERPT]
        if budget <= 0:
            break
        lines.append(f"[候选人] {excerpt[:budget]}")
        budget -= len(excerpt)
    # 尾条（结束语）
    if len(messages) > 1:
        lines.append(f"[面试官] {_text(messages[-1])[:200]}")
    return "\n".join(lines)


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

    try:
        overall = int(round(float(data["overall_score"])))
    except (KeyError, TypeError, ValueError) as e:
        raise ReportGenerateError("LLM 输出缺少有效 overall_score") from e
    overall = max(0, min(100, overall))

    dims_raw = data.get("dimension_scores") or {}
    dims = {}
    for k in DIMENSION_KEYS:
        try:
            dims[k] = max(0, min(100, int(round(float(dims_raw.get(k, overall))))))
        except (TypeError, ValueError):
            dims[k] = overall

    weaknesses = []
    for w in data.get("weaknesses") or []:
        if isinstance(w, dict) and (w.get("kp") or w.get("desc")):
            weaknesses.append({"kp": str(w.get("kp") or ""), "desc": str(w.get("desc") or "")})
        elif isinstance(w, str):
            weaknesses.append({"kp": "", "desc": w[:200]})
    if not weaknesses:
        weaknesses.append({"kp": "综合", "desc": "本场面试未暴露明显短板"})

    reviews = []
    for q in data.get("question_reviews") or []:
        if isinstance(q, dict):
            reviews.append({
                "title": str(q.get("title") or ""),
                "score": q.get("score"),
                "oneLineComment": str(q.get("one_line_comment") or q.get("oneLineComment") or "")[:200],
                "referenceAnswerLink": q.get("reference_answer_link") or q.get("referenceAnswerLink"),
            })

    return {
        "overallScore": overall,
        "dimensionScores": dims,
        "summary": str(data.get("summary") or "")[:600],
        "strengths": [str(s)[:200] for s in data.get("strengths") or []][:10],
        "weaknesses": weaknesses[:10],
        "suggestions": [str(s)[:300] for s in data.get("suggestions") or []][:5],
        "questionReviews": reviews[:20],
    }


# ---------------- 生成主流程 ----------------

async def generate_report(user_id: int, thread_id: str) -> dict:
    """读 checkpointer → P5 生成 → 结构化报告 dict（camelCase，回调载荷字段）"""
    graph = get_graph()  # RuntimeError（Redis 不可用）由调用方兜底
    snapshot = await graph.aget_state({"configurable": {"thread_id": thread_id}})
    if not snapshot.values:
        raise ReportGenerateError(f"面试 checkpoint 不存在: {thread_id}")
    values = snapshot.values

    scores_detail = build_scores_detail(values.get("scores") or [])
    transcript = build_transcript_digest(values.get("messages") or [])
    user_prompt = prompts.render_report(
        position_type=values.get("position_type") or "backend",
        difficulty=int(values.get("difficulty") or 2),
        scores_detail=scores_detail,
        transcript_digest=transcript,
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

    return parse_report(getattr(resp, "content", "") or "")


# ---------------- Kafka handler ----------------

async def handle_report_generate(req: dict) -> None:
    """消费 ai.report.generate：生成 → 回调落库；全链路 try-catch 兜底不死循环"""
    session_id = req.get("sessionId")
    user_id = req.get("userId")
    thread_id = req.get("threadId") or (f"interview-{session_id}" if session_id is not None else None)
    if session_id is None or user_id is None:
        logger.error("ai.report.generate missing sessionId/userId, skip: %s", req)
        return

    try:
        report = await generate_report(user_id, thread_id)
        payload = {"sessionId": session_id, "userId": user_id, "status": 1, **report}
        logger.info("report generated, sessionId=%s overall=%s dims=%s",
                    session_id, report["overallScore"], report["dimensionScores"])
    except (KeyResolveError, ReportGenerateError, RuntimeError) as e:
        # RuntimeError：面试图未初始化（Redis 不可用）；其余为生成链路失败
        logger.warning("report generate failed, sessionId=%s error=%s", session_id, e)
        payload = {"sessionId": session_id, "userId": user_id, "status": 2,
                   "error": str(e)[:200]}

    try:
        await post_internal_report(payload)
    except Exception:  # noqa: BLE001 - 回调失败仅告警，报告停留「生成中」
        logger.exception("report callback failed, sessionId=%s (报告停留生成中)", session_id)


kafka_io.register(settings.TOPIC_REPORT_GENERATE, handle_report_generate)
