# 开发环境启动脚本（生产经环境变量注入 AI_INTERNAL_TOKEN）
$env:AI_INTERNAL_TOKEN = "dev-internal-token-change-me"
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
