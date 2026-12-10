"""环境变量集中管理（dev 默认值与 Java 侧一致，生产经环境变量注入）"""
import os

# 服务间共享密钥（X-Internal-Token 双向校验共用一个变量，与 Java 侧 INTERNAL_TOKEN 同名同值，
# 勿另设 AI_INTERNAL_TOKEN——历史双变量会导致单边轮换后回调静默 401/403）
INTERNAL_TOKEN = os.environ.get("INTERNAL_TOKEN", "dev-internal-token-change-me")

# Kafka（虚拟机 Docker）
KAFKA_ADDR = os.environ.get("KAFKA_ADDR", "192.168.80.80:9092")
# Kafka 消费开关：本地无 Kafka 环境调试 HTTP 通道时可关闭
KAFKA_CONSUMER_ENABLED = os.environ.get("KAFKA_CONSUMER_ENABLED", "true").lower() == "true"
# 单条消息最多处理次数（含首次）；耗尽后投递 DLQ，避免异常消息阻塞整个消费组
KAFKA_CONSUMER_MAX_ATTEMPTS = max(1, int(os.environ.get("KAFKA_CONSUMER_MAX_ATTEMPTS", "3")))
# 重试指数退避基准（秒）：1s、2s、4s ...
KAFKA_RETRY_BACKOFF_SECONDS = max(0.0, float(os.environ.get("KAFKA_RETRY_BACKOFF_SECONDS", "1")))
# 毒丸/重试耗尽消息后缀；DLQ 投递成功后才提交原消息 offset
KAFKA_DLQ_SUFFIX = os.environ.get("KAFKA_DLQ_SUFFIX", ".dlq")

# interview-app 地址（调 /internal/keys/resolve 获取 BYOK 四要素，本机直连不走网关）
USER_SERVICE_URL = os.environ.get("USER_SERVICE_URL", "http://127.0.0.1:8081")

# LLM 单次调用超时（简答评分验收要求 30s 内出结果，超时即失败回传）
LLM_TIMEOUT_SECONDS = int(os.environ.get("LLM_TIMEOUT_SECONDS", "60"))

# Redis：LangGraph 面试官 Agent 的 Checkpointer 存储（虚拟机 Docker）
# 注意必须是 db 0：RediSearch 只允许在 db 0 建索引（非 db 0 报 "Cannot create index on db != 0"）
REDIS_URL = os.environ.get("REDIS_URL", "redis://:lzx060924@192.168.80.80:6379/0")
# 面试 checkpoint 保留天数（结束后归档 TTL 30 天；活跃会话读时续期）
INTERVIEW_CHECKPOINT_TTL_DAYS = int(os.environ.get("INTERVIEW_CHECKPOINT_TTL_DAYS", "30"))
# SSE 心跳间隔秒数（ping 间隔 15s）
SSE_PING_SECONDS = float(os.environ.get("SSE_PING_SECONDS", "15"))

# Topic 名（与 interview-app 的 KafkaTopicConfig 一致）
TOPIC_QUIZ_EVALUATE = "ai.quiz.evaluate"
TOPIC_QUIZ_RESULT = "ai.quiz.result"

# 报告生成请求（interview-app 的 interview 域生产，ai-service 消费）
TOPIC_REPORT_GENERATE = os.environ.get("TOPIC_REPORT_GENERATE", "ai.report.generate")

# 简历解析请求（interview-app 的 user 域生产，ai-service 消费）
TOPIC_RESUME_PARSE = os.environ.get("TOPIC_RESUME_PARSE", "ai.resume.parse")

# 业务单体地址（报告生成完成后回调 POST /internal/reports，本机直连不走网关；
# interview-app = user+question+interview+plan 四域合并，默认端口 8081）
INTERVIEW_SERVICE_URL = os.environ.get("INTERVIEW_SERVICE_URL", "http://127.0.0.1:8081")
