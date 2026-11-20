"""pytest 路径引导：确保 ai-service 根目录在 sys.path（可从任意目录跑 pytest）"""
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
