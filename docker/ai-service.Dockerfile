# =====================================================================
# ai-service 镜像（M10）：FastAPI + LangGraph（构建上下文为 ai-service/ 目录）
# =====================================================================
FROM python:3.11-slim
WORKDIR /app
COPY requirements.txt .
# 清华 PyPI 镜像（国内构建加速）
RUN pip install --no-cache-dir -r requirements.txt -i https://pypi.tuna.tsinghua.edu.cn/simple
COPY app ./app
ENV TZ=Asia/Shanghai PYTHONUNBUFFERED=1
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
