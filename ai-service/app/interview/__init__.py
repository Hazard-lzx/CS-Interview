"""LangGraph 面试官 Agent（M6）

模块布局：
- context  请求级上下文（BYOK Key 注入 / 测试用 LLM 工厂覆盖）
- state    InterviewState 与评分官结构化 Schema
- prompts  P1-P4 Prompt 模板（照抄 docs/05）
- nodes    状态图节点与纯代码路由函数
- graph    图组装 + Redis Checkpointer 生命周期
- api      03 文档 6.1 契约的 5 个接口（SSE 桥接）
"""
