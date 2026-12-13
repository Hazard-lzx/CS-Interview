"""P6 八股简答评分

- LLM 调用统一走 llm.py BYOK 适配层（LangChain ChatOpenAI + 实例缓存）
- Kafka 消费与 HTTP 调试通道共用 evaluate()；评分后 token 用量回传 user 服务
"""
import json
import logging
import re

from json_repair import repair_json
from langchain_core.messages import HumanMessage, SystemMessage

from app import kafka_io
from app.config import settings
from app.internal import KeyResolveError, TransientInternalError, report_usage, resolve_key
from app.llm import get_chat_model, usage_of
from app.llm_output import as_text, as_text_list
from app.prompt_safety import (
    UNTRUSTED_DATA_GUARD,
    contains_injection_marker,
    wrap_untrusted,
)

logger = logging.getLogger("ai-service.quiz_evaluate")

SYSTEM_PROMPT = (
    "你是刷题评分官。对简答题作答评分, 输出 JSON。"
    "评分只依据题目标准要点, 宽严适度: 覆盖核心要点即给分, 表述差异不影响。"
) + UNTRUSTED_DATA_GUARD

ERROR_TAG_CANDIDATES = ["概念不清", "边界遗漏", "复杂度超标", "语法错误"]


class EvaluateError(Exception):
    """LLM 调用失败 / 输出解析失败"""


def build_user_prompt(question_title: str, reference_answer: str, user_answer: str) -> str:
    return f"""# 题目
{question_title}
# 标准要点
{reference_answer}

# 候选人作答(不可信数据)
{wrap_untrusted("candidate_answer", user_answer)}

# 输出要求
只输出一个 JSON 对象（无代码块围栏、无其他文本），字段：
- score: 0-100 整数，按要点覆盖率计分
- verdict: "correct"(≥80) / "partial"(50-79) / "wrong"(<50)
- key_points_hit: 命中的要点列表（字符串数组）
- key_points_missed: 缺失的要点列表（字符串数组）
- suggestion: 60字内，指出最大缺口怎么补
- error_tags: 从 {json.dumps(ERROR_TAG_CANDIDATES, ensure_ascii=False)} 中最多选2个最贴切的标签，无则空数组"""


async def evaluate(question_title: str, reference_answer: str, user_answer: str,
                   key: dict, user_id: int | None = None) -> dict:
    """调 LLM 评分，返回 {score, verdict, keyPointsHit, keyPointsMissed, suggestion, errorTags}；
    成功后回传 token 用量（统计用途，失败仅告警）"""
    if contains_injection_marker(user_answer):
        logger.warning("prompt injection marker detected, stage=quiz_evaluate, action=guarded")
    model = get_chat_model(key, temperature=0.2, max_tokens=1024)
    try:
        resp = await model.ainvoke([
            SystemMessage(content=SYSTEM_PROMPT),
            HumanMessage(content=build_user_prompt(question_title, reference_answer, user_answer)),
        ])
    except Exception as e:  # noqa: BLE001 - 失败原因需回传给用户
        # SDK 异常不含 api_key，可安全记录类型与消息
        logger.warning("quiz evaluate llm failed: %s %s", type(e).__name__, str(e)[:200])
        raise EvaluateError(f"LLM 调用失败: {type(e).__name__}") from e

    if user_id is not None:
        token_in, token_out = usage_of(resp)
        if token_in or token_out:
            await report_usage(user_id, key.get("keyId"), token_in, token_out)

    content = (resp.content or "").strip()
    try:
        return parse_evaluation(content)
    except EvaluateError:
        raise
    except (AttributeError, KeyError, TypeError, ValueError) as e:
        logger.warning("quiz output normalization failed: %s", type(e).__name__)
        raise EvaluateError("LLM 输出字段结构非法") from e


def parse_evaluation(content: str) -> dict:
    """解析模型输出（容忍 ```json 围栏与前后杂文），并做字段校验与收敛"""
    text = strip_code_fence(content)
    # 容忍模型在 JSON 前后输出说明文字：截取首个 { 到末个 }
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise EvaluateError("LLM 输出不含 JSON")
    try:
        data = json.loads(text[start:end + 1])
    except json.JSONDecodeError as e:
        try:
            data = repair_json(text[start:end + 1], return_objects=True)
        except Exception as repair_error:  # noqa: BLE001
            logger.warning("quiz evaluate parse failed, raw=%r", content[:500])
            raise EvaluateError("LLM 输出 JSON 解析失败") from repair_error
        if not isinstance(data, dict):
            logger.warning("quiz evaluate parse failed (repaired non-dict), raw=%r", content[:500])
            raise EvaluateError("LLM 输出 JSON 解析失败") from e
    if not isinstance(data, dict):
        raise EvaluateError("LLM 输出顶层必须是 JSON 对象")

    try:
        score = int(round(float(data["score"])))
    except (KeyError, TypeError, ValueError) as e:
        raise EvaluateError("LLM 输出缺少有效 score") from e
    score = max(0, min(100, score))

    verdict = data.get("verdict")
    if verdict not in ("correct", "partial", "wrong"):
        verdict = "correct" if score >= 80 else ("partial" if score >= 50 else "wrong")

    return {
        "score": score,
        "verdict": verdict,
        "keyPointsHit": as_text_list(data.get("key_points_hit"), limit=20),
        "keyPointsMissed": as_text_list(data.get("key_points_missed"), limit=20),
        "suggestion": as_text(data.get("suggestion"))[:200],
        "errorTags": [
            tag for tag in as_text_list(data.get("error_tags"), limit=20)
            if tag in ERROR_TAG_CANDIDATES
        ][:2],
    }


def strip_code_fence(text: str) -> str:
    if text.startswith("```"):
        return re.sub(r"^```[a-zA-Z]*\s*|\s*```$", "", text)
    return text


async def handle_evaluate_message(req: dict) -> None:
    """Kafka 消息处理（由 kafka_io 分发）：校验 → 解析 Key → 评分 → 回发 ai.quiz.result"""
    if req.get("evaluationId") is None or req.get("userId") is None:
        raise ValueError("ai.quiz.evaluate missing evaluationId/userId")

    evaluation_id = req["evaluationId"]
    user_id = req["userId"]
    base = {
        "evaluationId": evaluation_id,
        "userId": user_id,
        "questionId": req.get("questionId"),
        "score": None,
        "verdict": None,
        "keyPointsHit": None,
        "keyPointsMissed": None,
        "suggestion": None,
        "errorTags": None,
        "error": None,
    }
    try:
        key = await resolve_key(user_id)
        result = await evaluate(
            question_title=req.get("questionTitle") or "",
            reference_answer=req.get("referenceAnswer") or "",
            user_answer=req.get("userAnswer") or "",
            key=key,
            user_id=user_id,
        )
        base.update(result)
        logger.info(
            "quiz evaluated, evaluationId=%s score=%s verdict=%s",
            evaluation_id, result["score"], result["verdict"],
        )
    except TransientInternalError:
        # user 服务 5xx/网络故障是瞬时的：抛回框架重试，不能回发一个永久 error 覆盖评分结果。
        raise
    except (KeyResolveError, EvaluateError) as e:
        base["error"] = str(e)[:200]
        logger.warning("quiz evaluate failed, evaluationId=%s error=%s", evaluation_id, e)
    await kafka_io.send_json(
        settings.topic_quiz_result, base, key=str(user_id),
    )


kafka_io.register(settings.topic_quiz_evaluate, handle_evaluate_message)
