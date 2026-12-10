# AI 面试官 Demo

一份可以直接跑起来的 AI 模拟面试：选岗位 → 自我介绍 → 逐题八股提问 → 自动追问 → 手写代码点评 → 生成评估报告。

面试引擎是项目里真实的那套 LangGraph 状态图（`app/interview/`），这里只是把外层的"运行环境"换掉了：不连 MySQL、不连 Redis、不连 Kafka、不依赖任何 Java 服务。

## 跑起来

```bash
cd ai-service

# 1. 装依赖（已有 .venv 可跳过）
python -m venv .venv
.venv/Scripts/pip install -r requirements.txt        # Windows
# source .venv/bin/activate && pip install -r requirements.txt   # macOS / Linux

# 2. 启动
python run_demo.py

# 3. 浏览器打开
#    http://127.0.0.1:8090
```

首次启动会在 `ai-service/` 下生成 `demo_interviews.db`（SQLite），存面试记录与报告。删掉它即清空所有历史。

端口被占用的话：`DEMO_PORT=8091 python run_demo.py`。

## 页面怎么用

1. 右上角点 **模型设置**，填 API Key 与模型名
   - DeepSeek：`https://api.deepseek.com` + `deepseek-v4-flash`（下拉选中后自动填好）
   - 任何 OpenAI 兼容服务都能用，填自己的 Base URL 即可
   - Key 只存在浏览器 localStorage，随请求头发给本服务，不落库、不写日志
2. 左侧选岗位、面试类型、难度、题目数，点 **开始面试**
3. 面试官先要自我介绍，然后按卷子逐题提问；回答偏弱会自动追问一层（最多两次）
4. 技术面最后有一道算法题，把代码粘进输入框提交，面试官会点评思路与复杂度
5. 结束（答完或点右上角"结束面试"）后点 **生成评估报告**

## 和生产链路的差异

| 环节 | 生产 | Demo |
|---|---|---|
| 面试状态存储 | Redis Checkpointer（跨进程可恢复） | `InMemorySaver`（进程内存，重启即丢对话） |
| 会话 / 消息 / 报告落库 | MySQL，Java 侧 MyBatis-Plus | SQLite，本服务自己写 |
| 出题 | question 服务按知识点组卷 | `app/demo/questions.py` 内置题库 |
| 取 API Key | user 服务 `/internal/keys/resolve`（加密存储） | 请求头直接带，不落库 |
| token 用量统计 | 回传 user 服务累计 | 跳过 |
| 异步任务触发 | Kafka（评分 / 报告 / 简历解析） | 不启用，全部走 HTTP |
| 算法题判题 | judge 服务沙箱跑用例 | 无沙箱，代码直接交给面试官点评 |
| 鉴权 | `X-Internal-Token` 内网共享密钥 | 无（Demo 直接面向浏览器） |

**没有差别的是面试逻辑本身**：13 个节点的状态图、双 Agent（提问官 / 评分官）隔离、追问路由规则、Prompt 体系、SSE 事件协议，全部与生产共用同一份代码。

## 代码位置

```
ai-service/
├── run_demo.py                  启动脚本
└── app/demo/
    ├── main.py                  FastAPI 实例 + 静态页挂载
    ├── api.py                   会话 CRUD / SSE 对话 / 报告接口
    ├── engine.py                内存图、SSE 桥接、报告生成
    ├── questions.py             内置题库与组卷
    ├── store.py                 SQLite 存储
    └── static/index.html        单页前端
```

`app/main.py`（生产入口）与 `app/demo/main.py` 是两个独立应用，互不影响。改 Demo 不会影响生产接口。

## SSE 事件协议

前端用 `fetch` + `ReadableStream` 消费（`EventSource` 无法携带自定义 Header，而 Key 要走 Header）：

```
event: token          data: {"content": "增量文本"}
event: message_done   data: {"tokenIn": 0, "tokenOut": 0}
event: stage          data: {"stage": "bagu", "index": 2, "total": 5}
event: interrupt      data: {"reason": "coding", "questionId": 901, "title": "两数之和", ...}
event: final          data: {"endedAt": "...", "reportStatus": "GENERATING"}
event: ping           data: {}           # 15 秒心跳，防止代理断连
event: error          data: {"code": 50100, "message": "..."}
```

## 常见问题

**报"LLM 调用失败，请检查 Key 与模型配置"**
Key 错、模型名不存在、或 Base URL 少了 `/v1`。DeepSeek 用 `https://api.deepseek.com`，OpenAI 用 `https://api.openai.com/v1`。

**重启服务后历史面试还在，但点进去不能继续**
会话记录存在 SQLite 里，但面试状态在内存中，重启即丢。点进去只会回放最后一条消息。生产版用 Redis 存快照，重启可以续面——这是 Demo 故意做简化的地方。

**算法题提交后没有"通过 / 不通过"**
Demo 没有沙箱判题服务，只把代码交给面试官点评。生产链路会先跑测试用例，把 `AC / WA / TLE` 和通过数交给面试官。

**同一个浏览器开两个标签页操作同一场面试**
后端对每场面试加了串行锁，第二个请求会等待而不是交错执行。
