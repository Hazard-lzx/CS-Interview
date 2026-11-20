"""调 user 服务内部接口：BYOK 四要素解析 + token 用量回传（明文 Key 仅内存使用，严禁落日志）"""
import logging

import httpx

from app import settings

logger = logging.getLogger("ai-service.internal")


class KeyResolveError(Exception):
    """无可用 Key / user 服务不可达"""


def _client(timeout: float = 10.0) -> httpx.AsyncClient:
    return httpx.AsyncClient(
        timeout=timeout,
        headers={"X-Internal-Token": settings.INTERNAL_TOKEN},
    )


async def resolve_key(user_id: int, usage: str = "AI_QUIZ") -> dict:
    """解析用户默认 Key，返回 {keyId, provider, apiKey, baseUrl, modelName}。

    usage 为使用场景标识（user 侧当前统一取默认 Key，预留扩展）。
    """
    url = f"{settings.USER_SERVICE_URL}/internal/keys/resolve"
    try:
        async with _client() as client:
            resp = await client.get(url, params={"userId": user_id, "usage": usage})
    except httpx.HTTPError as e:
        raise KeyResolveError(f"user 服务不可达: {type(e).__name__}") from e
    if resp.status_code != 200:
        raise KeyResolveError(f"user 服务响应异常: HTTP {resp.status_code}")
    body = resp.json()
    if body.get("code") != 0:
        raise KeyResolveError(body.get("message") or "Key 解析失败")
    data = body.get("data") or {}
    if not data.get("apiKey"):
        raise KeyResolveError("Key 数据不完整")
    return data


async def report_usage(user_id: int, key_id, token_in: int, token_out: int) -> None:
    """token 用量回传 user 服务（key_usage_stat 日粒度累计）；统计用途，失败仅告警不重试"""
    url = f"{settings.USER_SERVICE_URL}/internal/keys/usage-record"
    payload = {
        "userId": user_id,
        "keyId": key_id,
        "callCount": 1,
        "tokenIn": token_in,
        "tokenOut": token_out,
    }
    try:
        async with _client() as client:
            resp = await client.post(url, json=payload)
        if resp.status_code != 200 or resp.json().get("code") != 0:
            logger.warning("usage record rejected, userId=%s keyId=%s http=%s",
                           user_id, key_id, resp.status_code)
    except Exception:  # noqa: BLE001 - 统计失败不影响主流程
        logger.warning("usage record failed, userId=%s keyId=%s", user_id, key_id, exc_info=True)


async def post_internal_report(payload: dict) -> None:
    """报告回调 interview 服务（POST /internal/reports，m7-4）。

    非幂等安全语义：失败抛出由调用方决定（成功 status=1 / 失败 status=2 都走本通道，
    回调本身失败仅告警——报告停留「生成中」，不无限重试）。
    """
    url = f"{settings.INTERVIEW_SERVICE_URL}/internal/reports"
    async with _client(timeout=15.0) as client:
        resp = await client.post(url, json=payload)
    if resp.status_code != 200 or resp.json().get("code") != 0:
        raise RuntimeError(f"interview 报告回调被拒绝: HTTP {resp.status_code} {resp.text[:200]}")
    logger.info("report callback ok, sessionId=%s status=%s",
                payload.get("sessionId"), payload.get("status"))


async def post_resume_parse_result(payload: dict) -> None:
    """简历解析结果回调 user 服务（POST /internal/resumes/parse-result，M11）。

    成功 status=1 / 失败 status=2 都走本通道；回调失败由调用方兜底
    （简历停留「待解析」，用户重新上传可重触发）。
    """
    url = f"{settings.USER_SERVICE_URL}/internal/resumes/parse-result"
    async with _client(timeout=15.0) as client:
        resp = await client.post(url, json=payload)
    if resp.status_code != 200 or resp.json().get("code") != 0:
        raise RuntimeError(f"user 简历回调被拒绝: HTTP {resp.status_code} {resp.text[:200]}")
    logger.info("resume parse callback ok, resumeId=%s status=%s",
                payload.get("resumeId"), payload.get("status"))

