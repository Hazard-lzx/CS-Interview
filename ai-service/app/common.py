"""HTTP/SSE 通用助手

从 main.py 抽取的共享模块：ai-service 的接口层（main.py 与 interview/api.py）
共同使用同一套统一响应体、SSE 帧格式与内网鉴权——interview.api 从本模块导入，
避免「api → main → api」的循环导入。
"""
import json
import secrets

from fastapi import Header, HTTPException
from langchain_core.messages import AIMessage, HumanMessage, SystemMessage

from app.config import settings


def require_internal_token(x_internal_token: str | None = Header(None)) -> None:
    """内网鉴权：ai-service 不对外暴露，仅接受携带共享密钥的调用"""
    if not x_internal_token or not secrets.compare_digest(
        x_internal_token, settings.internal_token
    ):
        raise HTTPException(status_code=403, detail="invalid internal token")


def ok(data=None) -> dict:
    """统一响应体 {code, message, data}（与 Java 侧 R<T> 契约一致）"""
    return {"code": 0, "message": "ok", "data": data}


def sse_event(event: str, data) -> str:
    """SSE 帧（4.2 协议的 event/data 格式）"""
    return f"event: {event}\ndata: {json.dumps(data, ensure_ascii=False)}\n\n"


def to_lc_messages(items: list) -> list:
    """role/content 消息对象转 LangChain 消息；未知 role 显式报错。"""
    mapper = {"system": SystemMessage, "user": HumanMessage, "assistant": AIMessage}
    messages = []
    for item in items:
        role = item.role.lower()
        message_type = mapper.get(role)
        if message_type is None:
            raise ValueError(f"unsupported chat role: {item.role}")
        messages.append(message_type(content=item.content))
    return messages
