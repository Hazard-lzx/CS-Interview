"""P8 周计划生成（M9）—— docs/05-Prompt体系设计.md §8

HTTP 同步接口 POST /ai/plan/generate（plan 服务调用，plan 侧 90s 超时兜底 +
失败降级规则模板）。resolve_key(userId) 拉 BYOK，LLM 输出 JSON 解析
（容忍 ```json 围栏与前后杂文），字段收敛后返回；成功回传 token 用量。
"""
import json
import logging
import re

from fastapi import APIRouter, Depends
from langchain_core.messages import HumanMessage, SystemMessage
from pydantic import BaseModel, Field

from app.common import ok, require_internal_token
from app.internal import KeyResolveError, report_usage, resolve_key
from app.llm import get_chat_model, usage_of

logger = logging.getLogger("ai-service.plan_generate")

router = APIRouter()

PLAN_MAX_TOKENS = 2048  # 05 §0：计划 2048

SYSTEM_PROMPT = """你是备考规划师。基于候选人画像数据生成周计划, 输出 JSON。
规则:
1. 只编排学习任务, 不编造候选人没提供的信息
2. 弱点优先: mastery 最低的知识点优先排且权重更高
3. 任务必须具体可执行(含数量/时长/动作), 拒绝"加强学习"类空话
4. 每周 5-7 个任务, 含: 八股复习(quiz)、专题模拟面试(interview)、错题回顾(review)
5. deadline 临近(<4周)时压缩广度、聚焦弱项; 充裕时先补基础再攻弱项
6. 参考最近完成情况(recentPlans)避免重复安排已掌握内容"""


class WeakPoint(BaseModel):
    kpId: int
    kpName: str = ""
    mastery: float = 0.5


class PlanProfile(BaseModel):
    selfLevel: int = 2
    quizDays: int | None = None
    correctRate: float | None = None


class PlanGenerateRequest(BaseModel):
    """03 文档 §6.2 请求契约 + userId（BYOK resolve 用）"""

    userId: int
    targetPosition: str = "backend"
    deadline: str | None = None
    weeks: int = 4
    profile: PlanProfile = Field(default_factory=PlanProfile)
    weakPoints: list[WeakPoint] = Field(default_factory=list)
    recentPlans: list[str] = Field(default_factory=list)


def build_user_prompt(req: PlanGenerateRequest) -> str:
    p = req.profile
    weak = "; ".join(
        f"kpId={w.kpId}({w.kpName or '未命名'}, mastery={w.mastery:.2f})" for w in req.weakPoints
    ) or "（暂无画像数据，按通用后端路线编排）"
    recent = "; ".join(req.recentPlans) or "（无）"
    return f"""# 候选人
目标: {req.targetPosition} | deadline: {req.deadline or "未设定"} | 自评水平: {p.selfLevel}/5
近况: 近{p.quizDays or 0}天有刷题记录, 正确率{f"{p.correctRate:.0%}" if p.correctRate is not None else "未知"}

# 薄弱知识点(按掌握度升序, kpId 为唯一合法标识)
{weak}

# 近期计划完成情况
{recent}

请生成 {req.weeks} 周计划。

# 输出要求
只输出一个 JSON 对象（无代码块围栏、无其他文本），结构：
{{"title": "计划标题", "items": [{{"weekNo": 1, "dayNo": 1, "content": "任务描述", "kpIds": [21], "resourceType": "quiz"}}]}}
- dayNo 为周内第几天(1-7)，弹性任务用 null
- resourceType 仅限 quiz / interview / review
- kpIds 只能从上面薄弱知识点列表中的 kpId 原样取值，禁止编造其他数字"""


def _strip_fence(text: str) -> str:
    if text.startswith("```"):
        return re.sub(r"^```[a-zA-Z]*\s*|\s*```$", "", text)
    return text


class PlanGenerateError(Exception):
    """LLM 调用失败 / 输出解析失败（调用方降级规则模板）"""


def parse_plan(content: str, weeks: int, valid_kp_ids: set[int]) -> dict:
    """解析模型输出并做字段收敛（同 quiz/report 风格）"""
    text = _strip_fence(content.strip())
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise PlanGenerateError("LLM 输出不含 JSON")
    try:
        data = json.loads(text[start:end + 1])
    except json.JSONDecodeError as e:
        logger.warning("plan parse failed, raw=%r", content[:500])
        raise PlanGenerateError("LLM 输出 JSON 解析失败") from e

    title = str(data.get("title") or "").strip()[:128]
    if not title:
        raise PlanGenerateError("LLM 输出缺少 title")

    items = []
    for raw in (data.get("items") or [])[:60]:
        if not isinstance(raw, dict):
            continue
        content_text = str(raw.get("content") or "").strip()[:512]
        if not content_text:
            continue
        try:
            week_no = max(1, min(weeks, int(raw.get("weekNo") or 1)))
        except (TypeError, ValueError):
            week_no = 1
        day_no = raw.get("dayNo")
        try:
            day_no = max(1, min(7, int(day_no))) if day_no is not None else None
        except (TypeError, ValueError):
            day_no = None
        resource_type = str(raw.get("resourceType") or "quiz").lower()
        if resource_type not in ("quiz", "interview", "review"):
            resource_type = "quiz"
        kp_ids = []
        # 容错：模型可能输出 snake_case 或 camelCase（prompt 示例为 camelCase）
        raw_kps = raw.get("kpIds") if isinstance(raw.get("kpIds"), list) else raw.get("kp_ids")
        for kp in raw_kps if isinstance(raw_kps, list) else []:
            try:
                kp_id = int(kp)
            except (TypeError, ValueError):
                continue
            if kp_id > 0 and (not valid_kp_ids or kp_id in valid_kp_ids):
                if kp_id not in kp_ids:
                    kp_ids.append(kp_id)
        items.append({
            "weekNo": week_no,
            "dayNo": day_no,
            "content": content_text,
            "kpIds": kp_ids[:10],
            "resourceType": resource_type,
        })
    if not items:
        raise PlanGenerateError("LLM 输出无有效任务项")
    return {"title": title, "items": items}


@router.post("/ai/plan/generate", dependencies=[Depends(require_internal_token)])
async def plan_generate(req: PlanGenerateRequest):
    """周计划生成（同步返回；plan 侧超时兜底 + 失败降级规则模板）"""
    weeks = max(1, min(12, req.weeks))
    try:
        key = await resolve_key(req.userId, usage="AI_PLAN")
    except KeyResolveError as e:
        logger.warning("plan generate resolve_key failed, userId=%s error=%s", req.userId, e)
        return ok({"error": str(e), "title": None, "items": None})

    model = get_chat_model(key, temperature=0.2, max_tokens=PLAN_MAX_TOKENS)
    try:
        resp = await model.ainvoke([
            SystemMessage(content=SYSTEM_PROMPT),
            HumanMessage(content=build_user_prompt(req)),
        ])
    except Exception as e:  # noqa: BLE001 - 失败由 plan 侧降级
        logger.warning("plan generate llm failed: %s %s", type(e).__name__, str(e)[:200])
        return ok({"error": f"LLM 调用失败: {type(e).__name__}", "title": None, "items": None})

    if key.get("keyId") is not None:
        token_in, token_out = usage_of(resp)
        if token_in or token_out:
            await report_usage(req.userId, key["keyId"], token_in, token_out)

    valid_kp_ids = {w.kpId for w in req.weakPoints}
    raw_content = getattr(resp, "content", "") or ""
    # 调试：观察模型 kpIds 输出形态（内容不含敏感信息，截断防爆日志）
    logger.info("plan raw output head: %r", raw_content[:800])
    try:
        plan = parse_plan(raw_content, weeks, valid_kp_ids)
    except PlanGenerateError as e:
        return ok({"error": str(e), "title": None, "items": None})
    logger.info("plan generated, userId=%s weeks=%s items=%s", req.userId, weeks, len(plan["items"]))
    return ok(plan)
