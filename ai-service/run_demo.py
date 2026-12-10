"""一键启动 AI 面试官 Demo

    python run_demo.py

不依赖 MySQL / Redis / Kafka / 任何 Java 服务，只需装好 requirements.txt 里的包。
首次启动会在 ai-service/ 下生成 demo_interviews.db（SQLite，存会话与报告）。
"""
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import uvicorn  # noqa: E402

if __name__ == "__main__":
    port = int(os.environ.get("DEMO_PORT", "8090"))
    host = os.environ.get("DEMO_HOST", "127.0.0.1")
    print(f"AI 面试官 Demo 启动中 -> http://{host}:{port}")
    uvicorn.run("app.demo.main:app", host=host, port=port, reload=False)
