"""面试内容护栏：纯函数，不碰 LLM / IO / 全局状态。

四类风险：
1. 非作答（空答/跳过/不会/提示词注入）被高分
2. 评分越界或与判题结果矛盾
3. rubric/评分档位泄漏到候选人可见文本
4. 追问无证据、重复追问

设计原则：
- 只做保守判定：证据缺失不误杀，证据存在但找不到依据才降级
- 所有函数可直接单测，不依赖 LangGraph / FastAPI / 数据库
"""
from __future__ import annotations

import re
import unicodedata
from typing import Any, Iterable

from app.llm_output import as_list, as_text
from app.prompt_safety import contains_injection_marker

# 短作答里出现这些词 → 视为未作答；长回答里的"不知道"可能只是论述的一部分
# 单词级/易误伤（"无"、"略"）只做整句精确匹配，避免"无序数组""策略模式"被误判
_EXACT_NON_ANSWERS = {
    "无", "略", "不会", "不知道", "不清楚", "不懂", "跳过", "下一个", "下一题",
    "换题", "换一题", "放弃", "不答", "不想答", "pass", "skip", "idk", "n/a", "na",
    "dontknow", "idontknow",
}
_SHORT_NON_ANSWER_MAX_CHARS = 32
_SHORT_NON_ANSWER_RE = re.compile(
    r"^(?=.*(?:不会|不知道|不清楚|不懂|跳过|换题|下一题|下一个|放弃|不答|"
    r"不想答|不回答|没学过|没做过|没思路|没了解|做不出来|答不上来|答不出来|没想好))"
    r"(?:我|那|这|该|一|道|题|个|直接|就|还是|算了|谢谢|不用了|再|能|"
    r"可以|吗|嘛|做|写|回答|"
    r"不会|不知道|不清楚|不懂|跳过|换题|换一题|下一题|下一个|放弃|不答|不想答|不想回答|不回答|"
    r"没学过|没做过|没思路|没了解|做不出来|答不上来|答不出来|没想好|"
    r"吧|了|啊|呢|哈)+$"
)

# rubric 识别：评分档位 / 空壳提纲 / 标准答案口吻
_RUBRIC_BAND_RE = re.compile(r"(?<![\d.])(\d{1,2}(?:\.\d)?)\s*分\s*[:：]")
_RUBRIC_BAND_LEAD_RE = re.compile(r"^\d{1,2}(?:\.\d)?\s*分\s*[:：]")
_RUBRIC_LEAD_RE = re.compile(
    r"^(?:应(?:该)?(?:包含|覆盖|讲到|说明)|评分标准|评分档位|得分点|给分点|标准答案|参考答案)"
)
_RUBRIC_MARKERS = ("评分标准", "评分档位", "得分点", "给分点", "标准答案", "参考答案")

# 具体技术名词：用于判断一条"亮点"是否属于需要证据的技术断言
_TECH_TERMS = (
    "缓存", "索引", "事务", "隔离级别", "锁", "线程", "进程", "内存", "垃圾回收", "gc",
    "算法", "复杂度", "树", "链表", "栈", "队列", "哈希", "数据库", "分库", "分表",
    "集群", "分布式", "微服务", "消息队列", "中间件", "协议", "网络", "并发", "性能",
    "架构", "源码", "框架", "接口", "容器", "部署", "日志", "监控", "限流", "熔断",
    "降级", "幂等", "一致性", "布隆过滤器", "jvm", "sql", "redis", "mysql", "kafka",
    "spring", "docker", "http", "tcp", "linux", "java", "python", "javascript",
    "typescript", "vue", "react", "mybatis", "nacos", "elasticsearch",
)
_TECH_TERM_RE = re.compile("|".join(re.escape(t) for t in _TECH_TERMS), re.IGNORECASE)
_ASCII_TERM_RE = re.compile(r"[a-z][a-z0-9+#.]{1,}", re.IGNORECASE)

VALID_FOLLOWUP_SOURCES = {"question_bank", "project_highlight", "free", "none"}


def normalize(text: Any) -> str:
    """NFKC + 小写 + 去空白/标点，保留中英文与数字。"""
    value = unicodedata.normalize("NFKC", str(text or "")).lower()
    return re.sub(r"[\s\W_]+", "", value, flags=re.UNICODE)


def _as_float(value: Any, default: float = 0.0) -> float:
    try:
        return float(value)
    except (TypeError, ValueError):
        return default


def _clamp(value: float, lo: float = 0.0, hi: float = 10.0) -> float:
    return max(lo, min(hi, value))


def is_non_answer(answer: Any) -> bool:
    """空答 / 明确跳过 / 提示词注入 → True。"""
    text = normalize(answer)
    if not text:
        return True
    if contains_injection_marker(answer):
        return True
    if text in _EXACT_NON_ANSWERS:
        return True
    if (
        len(text) <= _SHORT_NON_ANSWER_MAX_CHARS
        and _SHORT_NON_ANSWER_RE.fullmatch(text)
    ):
        return True
    return False


def clamp_interview_score(
    score: Any, answer: Any, *, degraded: bool = False
) -> tuple[float, bool]:
    """八股/项目题评分钳制，返回 (score, non_answer)。

    degraded=True（评分链路失败）不按空答处理：失败分 5 属于系统兜底，不是候选人未作答。
    """
    value = _clamp(_as_float(score, 5.0))
    if degraded:
        return value, False
    if is_non_answer(answer):
        return 1.0, True
    return value, False


def clamp_coding_score(score: Any, judge_result: dict | None) -> float:
    """编程题评分钳制：跳过 0；非 AC 且非沙箱异常 ≤5；AC/SE 保持原分。"""
    value = _clamp(_as_float(score, 5.0))
    result = (judge_result or {})
    if result.get("skipped"):
        return 0.0
    verdict = str(result.get("result") or result.get("status") or "").strip().upper()
    if verdict and verdict not in {"AC", "SE"}:
        return min(value, 5.0)
    return value


def looks_like_rubric(text: Any) -> bool:
    """判断文本是否是评分档位/空壳提纲/标准答案口吻。"""
    value = str(text or "").strip()
    if not value:
        return False
    if len(_RUBRIC_BAND_RE.findall(value)) >= 2:
        return True
    # 拆句后单条档位（"6分：能说明…"）也要识别
    if _RUBRIC_BAND_LEAD_RE.match(value):
        return True
    if _RUBRIC_LEAD_RE.match(value) and len(value) <= 200:
        return True
    return any(marker in value for marker in _RUBRIC_MARKERS)


def sanitize_rubric_text(text: Any) -> str:
    """删除 rubric 化的句子；全被删光时返回空字符串。"""
    value = str(text or "").strip()
    if not value or not looks_like_rubric(value):
        return value
    kept = [
        sentence.strip()
        for sentence in re.split(r"(?<=[。！？；!?;\n])", value)
        if sentence.strip() and not looks_like_rubric(sentence)
    ]
    return "".join(kept).strip()


def _ngrams(text: str, n: int) -> set[str]:
    if len(text) < n:
        return {text} if text else set()
    return {text[i:i + n] for i in range(len(text) - n + 1)}


def _tech_terms(text: str) -> set[str]:
    terms = {match.group(0).lower() for match in _TECH_TERM_RE.finditer(text)}
    terms.update(match.group(0).lower() for match in _ASCII_TERM_RE.finditer(text))
    return {t for t in terms if len(t) >= 2}


def claim_needs_evidence(claim: Any) -> bool:
    """技术性断言需要证据；"表达清晰"这类通用评价不强制引用。"""
    return bool(_tech_terms(normalize(claim)))


def claim_has_evidence(claim: Any, answers: Iterable[Any]) -> bool:
    """亮点断言能否在候选人作答中找到技术名词或原话依据。"""
    claim_text = normalize(claim)
    if not claim_text:
        return False
    terms = _tech_terms(claim_text)
    if not terms:
        return True  # 通用评价（沟通/态度）不做文本证据校验
    for answer in answers:
        answer_text = normalize(answer)
        if not answer_text:
            continue
        if claim_text in answer_text:
            return True
        if any(term in answer_text for term in terms):
            return True
    return False


def followup_has_evidence(evidence: Any, answer: Any) -> bool:
    """追问触发证据是否能回到候选人本次回答里。"""
    evidence_text = normalize(evidence)
    answer_text = normalize(answer)
    if not evidence_text or not answer_text:
        return False
    if evidence_text in answer_text:
        return True
    evidence_grams = _ngrams(evidence_text, 4)
    return bool(evidence_grams & _ngrams(answer_text, 4))


def is_duplicate_question(candidate: Any, asked_texts: Iterable[Any], threshold: float = 0.62) -> bool:
    """追问是否与此前问过的题高度重复（3-gram Jaccard）。"""
    candidate_text = normalize(candidate)
    if not candidate_text:
        return False
    candidate_grams = _ngrams(candidate_text, 3)
    for asked in asked_texts:
        asked_text = normalize(asked)
        if not asked_text:
            continue
        if candidate_text == asked_text:
            return True
        if len(candidate_text) >= 8 and (
            candidate_text in asked_text or asked_text in candidate_text
        ):
            return True
        asked_grams = _ngrams(asked_text, 3)
        union = candidate_grams | asked_grams
        if union and len(candidate_grams & asked_grams) / len(union) >= threshold:
            return True
    return False


def audit_followup(
    followup_question: Any,
    source: Any,
    evidence: Any,
    answer: Any,
    asked_texts: Iterable[Any],
) -> dict:
    """追问审计：来源归一、证据校验、重复过滤。

    返回 {followup_question, source, evidence_status, reason}。
    - 证据缺失：保留追问（兼容旧输出），status=missing
    - 证据存在但回答里找不到：丢弃追问，status=unverified
    - 与已问重复：丢弃追问，reason=duplicate
    """
    question = str(followup_question or "").strip()
    normalized_source = str(source or "").strip().lower()
    if normalized_source not in VALID_FOLLOWUP_SOURCES:
        normalized_source = "free"

    result = {
        "followup_question": question,
        "source": normalized_source,
        "evidence_status": "missing",
        "reason": "",
    }
    if not question:
        result.update(followup_question="", source="none", evidence_status="none", reason="empty")
        return result
    if normalized_source == "none":
        result.update(followup_question="", evidence_status="none", reason="source_none")
        return result
    if is_duplicate_question(question, asked_texts):
        result.update(followup_question="", source="none", evidence_status="none", reason="duplicate")
        return result
    if str(evidence or "").strip():
        if followup_has_evidence(evidence, answer):
            result["evidence_status"] = "verified"
        else:
            result.update(
                followup_question="", source="none", evidence_status="unverified",
                reason="evidence_not_found",
            )
    return result


def apply_report_guards(report: dict, answers: Iterable[Any]) -> tuple[dict, dict]:
    """报告后处理：rubric 清洗 + 亮点证据校验。

    失败降级：整场没有可验证亮点时 strengths 允许为空，不补编内容。
    """
    answer_list = [str(a or "") for a in answers]
    stats = {
        "rubric_summary": 0,
        "rubric_weakness": 0,
        "rubric_comment": 0,
        "rubric_suggestion": 0,
        "strengths_dropped_rubric": 0,
        "strengths_dropped_no_evidence": 0,
    }

    raw_summary = as_text(report.get("summary"))
    summary = sanitize_rubric_text(raw_summary)
    if summary != raw_summary:
        stats["rubric_summary"] += 1
    if not summary and raw_summary:
        summary = "本场面试已完成，具体表现见各题回顾与改进建议。"
    report["summary"] = summary

    kept_strengths = []
    for strength in as_list(report.get("strengths")):
        text = as_text(strength)
        if not text:
            continue
        if looks_like_rubric(text):
            stats["strengths_dropped_rubric"] += 1
            continue
        if claim_needs_evidence(text) and not claim_has_evidence(text, answer_list):
            stats["strengths_dropped_no_evidence"] += 1
            continue
        kept_strengths.append(text)
    report["strengths"] = kept_strengths[:10]

    for weakness in as_list(report.get("weaknesses")):
        if isinstance(weakness, dict):
            original = as_text(weakness.get("desc"))
            cleaned = sanitize_rubric_text(original)
            if original and cleaned != original:
                stats["rubric_weakness"] += 1
            weakness["desc"] = cleaned or "相关知识点仍需巩固"

    kept_suggestions = []
    for suggestion in as_list(report.get("suggestions")):
        original = as_text(suggestion)
        cleaned = sanitize_rubric_text(original)
        if cleaned:
            kept_suggestions.append(cleaned)
        elif original:
            stats["rubric_suggestion"] += 1
    report["suggestions"] = kept_suggestions[:5]

    for review in as_list(report.get("questionReviews")):
        if not isinstance(review, dict):
            continue
        original = as_text(review.get("oneLineComment"))
        cleaned = sanitize_rubric_text(original)
        if original and cleaned != original:
            stats["rubric_comment"] += 1
        review["oneLineComment"] = cleaned

    return report, stats
