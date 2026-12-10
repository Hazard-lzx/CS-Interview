"""Demo 独立入口

一条命令起服务（不依赖 MySQL / Redis / Kafka / 任何 Java 服务）：
    python run_demo.py
然后浏览器打开 http://127.0.0.1:8090

与生产入口 app.main 完全隔离：不注册内网鉴权、不连 Kafka、不连 Redis，
面试状态存在进程内存里（重启后会话记录还在，但无法继续对话）。
"""
import os
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import FastAPI
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

from app.demo import api, engine, store

_HERE = Path(__file__).resolve().parent
_STATIC_DIR = _HERE / "static"
_DB_PATH = Path(os.environ.get("DEMO_DB_PATH") or _HERE.parents[1] / "demo_interviews.db")


@asynccontextmanager
async def lifespan(_: FastAPI):
    store.init(_DB_PATH)
    engine.init()
    yield


app = FastAPI(title="CS Interview · AI 面试官 Demo", version="1.0.0", lifespan=lifespan)
app.include_router(api.router)
app.mount("/static", StaticFiles(directory=_STATIC_DIR), name="static")


@app.get("/health")
async def health():
    return {"service": "cs-interview-demo", "status": "UP"}


@app.get("/")
async def index():
    return FileResponse(_STATIC_DIR / "index.html")
