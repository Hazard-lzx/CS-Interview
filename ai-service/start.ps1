# 开发环境启动脚本：配置由 app/config.py 从 .env 或环境变量加载
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
python -m uvicorn app.main:app --host 0.0.0.0 --port 8000
