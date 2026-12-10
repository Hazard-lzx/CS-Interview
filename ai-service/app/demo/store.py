"""SQLite 会话存储

Demo 演示时替代 Java 侧 interview 服务的落库职责：会话、消息、评估报告都存在
一个本地 sqlite 文件里。生产链路里这些表在 MySQL，由 Java 用 MyBatis-Plus 读写。

所有操作都是同步 sqlite3 调用，用 asyncio.to_thread 放到线程池，避免阻塞事件循环。
"""
import asyncio
import json
import logging
import sqlite3
import uuid
from datetime import datetime, timezone
from pathlib import Path

logger = logging.getLogger("ai-service.demo.store")

_db_path: Path | None = None

_SCHEMA = """
CREATE TABLE IF NOT EXISTS sessions (
    id              INTEGER PRIMARY KEY AUTOINCREMENT,
    thread_id       TEXT NOT NULL UNIQUE,
    position        TEXT NOT NULL,
    interview_type  TEXT NOT NULL,
    difficulty      INTEGER NOT NULL,
    question_count  INTEGER NOT NULL,
    paper           TEXT NOT NULL,
    status          INTEGER NOT NULL DEFAULT 1,
    overall         REAL,
    report          TEXT,
    created_at      TEXT NOT NULL,
    finished_at     TEXT
);

CREATE TABLE IF NOT EXISTS messages (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id  INTEGER NOT NULL,
    role        TEXT NOT NULL,
    content     TEXT NOT NULL,
    stage       TEXT,
    created_at  TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_messages_session ON messages(session_id, id);
"""


def _now() -> str:
    return datetime.now(timezone.utc).astimezone().isoformat(timespec="seconds")


def init(path: str | Path) -> None:
    """建库建表（幂等）。path 传 :memory: 时进程内共享同一连接池不可行，
    因此 Demo 固定使用文件库，默认落在 ai-service/demo_interviews.db。"""
    global _db_path
    _db_path = Path(path)
    _db_path.parent.mkdir(parents=True, exist_ok=True)
    with sqlite3.connect(_db_path) as conn:
        conn.executescript(_SCHEMA)
    logger.info("sqlite ready, path=%s", _db_path)


def _connect() -> sqlite3.Connection:
    if _db_path is None:
        raise RuntimeError("store 未初始化，请先调用 init()")
    conn = sqlite3.connect(_db_path, timeout=10)
    conn.row_factory = sqlite3.Row
    return conn


# ---------------- 同步实现（在线程池里跑） ----------------

def _create_sync(position: str, interview_type: str, difficulty: int,
                 paper: list[dict]) -> dict:
    thread_id = f"interview-{uuid.uuid4().hex[:12]}"
    with _connect() as conn:
        cur = conn.execute(
            "INSERT INTO sessions (thread_id, position, interview_type, difficulty,"
            " question_count, paper, status, created_at) VALUES (?,?,?,?,?,?,1,?)",
            (thread_id, position, interview_type, difficulty, len(paper),
             json.dumps(paper, ensure_ascii=False), _now()),
        )
        session_id = int(cur.lastrowid)
    return {"id": session_id, "threadId": thread_id}


def _row_to_session(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "threadId": row["thread_id"],
        "position": row["position"],
        "interviewType": row["interview_type"],
        "difficulty": row["difficulty"],
        "questionCount": row["question_count"],
        "paper": json.loads(row["paper"]),
        "status": row["status"],
        "overall": row["overall"],
        "report": json.loads(row["report"]) if row["report"] else None,
        "createdAt": row["created_at"],
        "finishedAt": row["finished_at"],
    }


def _get_sync(session_id: int) -> dict | None:
    with _connect() as conn:
        row = conn.execute("SELECT * FROM sessions WHERE id = ?", (session_id,)).fetchone()
    return _row_to_session(row) if row else None


def _list_sync(limit: int) -> list[dict]:
    with _connect() as conn:
        rows = conn.execute(
            "SELECT id, thread_id, position, interview_type, difficulty, question_count,"
            " status, overall, created_at, finished_at FROM sessions"
            " ORDER BY id DESC LIMIT ?", (limit,),
        ).fetchall()
    return [{
        "id": r["id"],
        "threadId": r["thread_id"],
        "position": r["position"],
        "interviewType": r["interview_type"],
        "difficulty": r["difficulty"],
        "questionCount": r["question_count"],
        "status": r["status"],
        "overall": r["overall"],
        "createdAt": r["created_at"],
    } for r in rows]


def _append_sync(session_id: int, role: str, content: str, stage: str | None) -> int:
    with _connect() as conn:
        cur = conn.execute(
            "INSERT INTO messages (session_id, role, content, stage, created_at)"
            " VALUES (?,?,?,?,?)",
            (session_id, role, content, stage, _now()),
        )
        return int(cur.lastrowid)


def _messages_sync(session_id: int) -> list[dict]:
    with _connect() as conn:
        rows = conn.execute(
            "SELECT id, role, content, stage, created_at FROM messages"
            " WHERE session_id = ? ORDER BY id", (session_id,),
        ).fetchall()
    return [dict(r) for r in rows]


def _finish_sync(session_id: int) -> None:
    with _connect() as conn:
        conn.execute(
            "UPDATE sessions SET status = 2, finished_at = ? WHERE id = ?",
            (_now(), session_id),
        )


def _save_report_sync(session_id: int, overall: float | None, report: dict) -> None:
    with _connect() as conn:
        conn.execute(
            "UPDATE sessions SET status = 2, overall = ?, report = ? WHERE id = ?",
            (overall, json.dumps(report, ensure_ascii=False), session_id),
        )


def _delete_sync(session_id: int) -> None:
    with _connect() as conn:
        conn.execute("DELETE FROM messages WHERE session_id = ?", (session_id,))
        conn.execute("DELETE FROM sessions WHERE id = ?", (session_id,))


# ---------------- 异步门面 ----------------

async def create_session(position: str, interview_type: str, difficulty: int,
                         paper: list[dict]) -> dict:
    return await asyncio.to_thread(_create_sync, position, interview_type, difficulty, paper)


async def get_session(session_id: int) -> dict | None:
    return await asyncio.to_thread(_get_sync, session_id)


async def list_sessions(limit: int = 50) -> list[dict]:
    return await asyncio.to_thread(_list_sync, limit)


async def append_message(session_id: int, role: str, content: str,
                         stage: str | None = None) -> int:
    if not content.strip():
        return 0
    return await asyncio.to_thread(_append_sync, session_id, role, content, stage)


async def list_messages(session_id: int) -> list[dict]:
    return await asyncio.to_thread(_messages_sync, session_id)


async def finish_session(session_id: int) -> None:
    """标记面试已结束（报告可能还没生成）"""
    await asyncio.to_thread(_finish_sync, session_id)


async def save_report(session_id: int, overall: float | None, report: dict) -> None:
    await asyncio.to_thread(_save_report_sync, session_id, overall, report)


async def delete_session(session_id: int) -> None:
    await asyncio.to_thread(_delete_sync, session_id)
