"""环境变量集中管理（dev 默认值与 Java 侧一致，生产经环境变量注入）"""
import os

# 服务间共享密钥（与 user/question 服务 internal-token 一致）
INTERNAL_TOKEN = os.environ.get("AI_INTERNAL_TOKEN", "dev-internal-token-change-me")

# Kafka（虚拟机 Docker）
KAFKA_ADDR = os.environ.get("KAFKA_ADDR", "192.168.80.80:9092")
# Kafka 消费开关：本地无 Kafka 环境调试 HTTP 通道时可关闭
KAFKA_CONSUMER_ENABLED = os.environ.get("KAFKA_CONSUMER_ENABLED", "true").lower() == "true"

# user 服务地址（调 /internal/keys/resolve 获取 BYOK 四要素，本机直连不走网关）
USER_SERVICE_URL = os.environ.get("USER_SERVICE_URL", "http://127.0.0.1:8081")

# LLM 单次调用超时（简答评分验收要求 30s 内出结果，超时即失败回传）
LLM_TIMEOUT_SECONDS = int(os.environ.get("LLM_TIMEOUT_SECONDS", "60"))

# Redis（M6）：LangGraph 面试官 Agent 的 Checkpointer 存储（虚拟机 Docker）
# 注意必须是 db 0：RediSearch 只允许在 db 0 建索引（非 db 0 报 "Cannot create index on db != 0"）
REDIS_URL = os.environ.get("REDIS_URL", "redis://:lzx060924@192.168.80.80:6379/0")
# 面试 checkpoint 保留天数（04 文档 §4：结束后归档 TTL 30 天；活跃会话读时续期）
INTERVIEW_CHECKPOINT_TTL_DAYS = int(os.environ.get("INTERVIEW_CHECKPOINT_TTL_DAYS", "30"))
# SSE 心跳间隔秒数（03 文档 4.2：ping 15s）
SSE_PING_SECONDS = float(os.environ.get("SSE_PING_SECONDS", "15"))

# Topic 名（与 question 服务 KafkaTopicConfig 一致）
TOPIC_QUIZ_EVALUATE = "ai.quiz.evaluate"
TOPIC_QUIZ_RESULT = "ai.quiz.result"

# M7 m7-4：报告生成请求（interview 生产，ai-service 消费）
TOPIC_REPORT_GENERATE = os.environ.get("TOPIC_REPORT_GENERATE", "ai.report.generate")

# M11：简历解析请求（user 生产，ai-service 消费）
TOPIC_RESUME_PARSE = os.environ.get("TOPIC_RESUME_PARSE", "ai.resume.parse")

# interview 服务地址（报告生成完成后回调 POST /internal/reports，本机直连不走网关）
INTERVIEW_SERVICE_URL = os.environ.get("INTERVIEW_SERVICE_URL", "http://127.0.0.1:8083")
