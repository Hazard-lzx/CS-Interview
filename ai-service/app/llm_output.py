"""LLM 顶层字段类型收敛工具。"""
from __future__ import annotations

from typing import Any


def as_text(value: Any, *, default: str = "") -> str:
    """标量转文本；容器和 None 不参与文本字段，避免 str(list/dict) 形成脏数据。"""
    if value is None or isinstance(value, (dict, list, tuple, set)):
        return default
    return str(value).strip()


def as_list(value: Any) -> list:
    """列表原样返回；单个 dict/标量包装为单元素列表；其他空值返回空列表。"""
    if isinstance(value, list):
        return value
    if isinstance(value, tuple):
        return list(value)
    if value is None:
        return []
    return [value]


def as_dict(value: Any) -> dict:
    return value if isinstance(value, dict) else {}


def as_text_list(
    value: Any,
    *,
    limit: int | None = None,
    max_chars: int | None = None,
) -> list[str]:
    """将列表/单字符串/单标量收敛为去空文本列表。"""
    items: list[str] = []
    for item in as_list(value):
        text = as_text(item)
        if not text:
            continue
        items.append(text[:max_chars] if max_chars is not None else text)
        if limit is not None and len(items) >= limit:
            break
    return items
