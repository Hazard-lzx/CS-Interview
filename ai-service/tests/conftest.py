"""pytest 路径引导：确保 ai-service 根目录在 sys.path（可从任意目录跑 pytest）"""
import os
import sys
from pathlib import Path

# 测试不依赖开发者本地 .env：提供最小、可重复的配置。
os.environ.setdefault("INTERNAL_TOKEN", "test-internal-token")
os.environ.setdefault("REDIS_URL", "redis://127.0.0.1:6379/0")
os.environ.setdefault("KAFKA_CONSUMER_ENABLED", "false")

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
