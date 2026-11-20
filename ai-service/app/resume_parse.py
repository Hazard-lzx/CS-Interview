"""P10 简历结构化解析（M11）—— docs/05-Prompt体系设计.md §10

Kafka 消费 ai.resume.parse（user 服务上传简历后生产，载荷含 Java 侧已提取的纯文本）：
1. resolve_key(userId, AI_RESUME) 拿 BYOK → P10 模板 + 结构化输出（temp 0.2）
2. 解析容忍 ```json 围栏与前后杂文；skills/projects/education 字段收敛
3. HTTP 回调 user POST /internal/resumes/parse-result 落库（status=1/2）

失败语义（同 report_generate）：try-catch 全包不无限重试，毒丸跳过；
回调失败仅告警——简历停留「待解析」，用户重新上传可触发（MD5 去重会重发解析）。
"""
import json
import logging
import re

from json_repair import repair_json
from langchain_core.messages import HumanMessage, SystemMessage

from app import kafka_io, settings
from app.internal import KeyResolveError, post_resume_parse_result, report_usage, resolve_key
from app.llm import get_chat_model, usage_of

logger = logging.getLogger("ai-service.resume_parse")

PARSE_MAX_TOKENS = 2048
MAX_ITEMS = {"skills": 30, "projects": 10, "highlights": 8}

SYSTEM_PROMPT = (
    "你是简历解析官。从简历全文提取结构化信息, 输出 JSON。"
    "只提取简历中明确存在的内容, 不推断、不补全、不做任何评价。"
)

USER_PROMPT = """# 简历全文
{resume_text}

# 输出要求
只输出一个 JSON 对象（无代码块围栏、无其他文本），字段：
- skills: [{{"name": "技术名", "level": "了解/熟悉/精通"}}] — level 仅按简历自述, 简历未写则填"熟悉"
- projects: [{{"name": "项目名", "role": "担任角色", "stack": ["技术栈"], "highlights": ["简历自述亮点原文"]}}] — highlights 为简历原文表述
- education: {{"school": "学校", "major": "专业", "degree": "学历"}}

技能名保留简历原词（如 "Spring Boot"、"Redis"、"MySQL"）；无项目或无教育信息时对应字段给空列表/空对象。"""


class ResumeParseError(Exception):
    """LLM 调用失败 / 输出解析失败"""


def build_user_prompt(resume_text: str) -> str:
    return USER_PROMPT.format(resume_text=resume_text)


def parse_resume(content: str) -> dict:
    """解析模型输出（容忍围栏/前后杂文），并做字段收敛"""
    text = content.strip()
    if text.startswith("```"):
        text = re.sub(r"^```[a-zA-Z]*\s*|\s*```$", "", text)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise ResumeParseError("LLM 输出不含 JSON")
    fragment = text[start:end + 1]
    try:
        data = json.loads(fragment)
    except json.JSONDecodeError:
        # 模型可能在字符串值里输出未转义英文双引号，json.loads 失败时用 json_repair 修复兜底
        try:
            data = repair_json(fragment, return_objects=True)
        except Exception as e:  # noqa: BLE001 - 修复也失败才报错
            logger.warning("resume parse failed, raw=%r", content[:500])
            raise ResumeParseError("LLM 输出 JSON 解析失败") from e
        if not isinstance(data, dict):
            logger.warning("resume parse failed (repaired non-dict), raw=%r", content[:500])
            raise ResumeParseError("LLM 输出 JSON 解析失败")

    skills = []
    for s in data.get("skills") or [][:MAX_ITEMS["skills"]]:
        if isinstance(s, dict) and s.get("name"):
            level = str(s.get("level") or "熟悉")
            if level not in ("了解", "熟悉", "精通"):
                level = "熟悉"
            skills.append({"name": str(s["name"])[:64], "level": level})
        elif isinstance(s, str) and s.strip():
            skills.append({"name": s.strip()[:64], "level": "熟悉"})
    if not skills:
        raise ResumeParseError("未从简历中解析出任何技能")

    projects = []
    for p in (data.get("projects") or [])[:MAX_ITEMS["projects"]]:
        if not isinstance(p, dict) or not p.get("name"):
            continue
        projects.append({
            "name": str(p["name"])[:128],
            "role": str(p.get("role") or "")[:64],
            "stack": [str(x)[:64] for x in p.get("stack") or []][:10],
            "highlights": [str(h)[:200] for h in p.get("highlights") or []][:MAX_ITEMS["highlights"]],
        })

    education = data.get("education") if isinstance(data.get("education"), dict) else {}
    education = {
        "school": str(education.get("school") or "")[:128],
        "major": str(education.get("major") or "")[:128],
        "degree": str(education.get("degree") or "")[:32],
    }

    return {"skills": skills, "projects": projects, "education": education}


async def parse_resume_llm(user_id: int, resume_text: str) -> dict:
    """P10 解析主流程：BYOK → LLM → 结构化 dict"""
    key = await resolve_key(user_id, usage="AI_RESUME")
    model = get_chat_model(key, temperature=0.2, max_tokens=PARSE_MAX_TOKENS)
    try:
        resp = await model.ainvoke([
            SystemMessage(content=SYSTEM_PROMPT),
            HumanMessage(content=build_user_prompt(resume_text)),
        ])
    except Exception as e:  # noqa: BLE001 - 失败原因需回传 status=2
        logger.warning("resume llm failed: %s %s", type(e).__name__, str(e)[:200])
        raise ResumeParseError(f"LLM 调用失败: {type(e).__name__}") from e

    if key.get("keyId") is not None:
        token_in, token_out = usage_of(resp)
        if token_in or token_out:
            await report_usage(user_id, key["keyId"], token_in, token_out)

    return parse_resume(getattr(resp, "content", "") or "")


# ---------------- Kafka handler ----------------

async def handle_resume_parse(req: dict) -> None:
    """消费 ai.resume.parse：解析 → 回调落库；全链路 try-catch 兜底不死循环"""
    resume_id = req.get("resumeId")
    user_id = req.get("userId")
    text = req.get("text") or ""
    if resume_id is None or user_id is None or not text.strip():
        logger.error("ai.resume.parse missing resumeId/userId/text, skip: %s",
                     {k: v for k, v in req.items() if k != "text"})
        return

    try:
        content = await parse_resume_llm(user_id, text)
        payload = {
            "resumeId": resume_id, "userId": user_id, "status": 1,
            "content": json.dumps(content, ensure_ascii=False),
        }
        logger.info("resume parsed, resumeId=%s skills=%s projects=%s",
                    resume_id, len(content["skills"]), len(content["projects"]))
    except (KeyResolveError, ResumeParseError) as e:
        logger.warning("resume parse failed, resumeId=%s error=%s", resume_id, e)
        payload = {"resumeId": resume_id, "userId": user_id, "status": 2, "error": str(e)[:200]}

    try:
        await post_resume_parse_result(payload)
    except Exception:  # noqa: BLE001 - 回调失败仅告警，简历停留「待解析」
        logger.exception("resume parse callback failed, resumeId=%s (简历停留待解析)", resume_id)


kafka_io.register(settings.TOPIC_RESUME_PARSE, handle_resume_parse)
