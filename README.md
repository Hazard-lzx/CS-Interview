# CS Interview · AI 模拟面试与学习平台

<p align="center">
  <img src="https://img.shields.io/badge/Spring%20Cloud-2023.0.1-6DB33F?style=flat&logo=spring" alt="Spring Cloud">
  <img src="https://img.shields.io/badge/Spring%20Boot-3.2.5-6DB33F?style=flat&logo=springboot" alt="Spring Boot">
  <img src="https://img.shields.io/badge/Java-17-ED8B00?style=flat&logo=openjdk" alt="Java">
  <img src="https://img.shields.io/badge/Python-3.11-3776AB?style=flat&logo=python" alt="Python">
  <img src="https://img.shields.io/badge/FastAPI-%3E%3D0.111-009688?style=flat&logo=fastapi" alt="FastAPI">
  <img src="https://img.shields.io/badge/LangGraph-1.1-1C3C3C?style=flat&logo=langchain" alt="LangGraph">
  <img src="https://img.shields.io/badge/go--judge-1.13-00ADD8?style=flat&logo=go" alt="go-judge">
  <img src="https://img.shields.io/badge/Vue%203-4FC08D?style=flat&logo=vuedotjs" alt="Vue 3">
  <img src="https://img.shields.io/badge/TypeScript-5-3178C6?style=flat&logo=typescript" alt="TypeScript">
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat&logo=mysql" alt="MySQL">
  <img src="https://img.shields.io/badge/Redis-8-DC382D?style=flat&logo=redis" alt="Redis">
  <img src="https://img.shields.io/badge/Elasticsearch-8.x-005571?style=flat&logo=elasticsearch" alt="Elasticsearch">
  <img src="https://img.shields.io/badge/Kafka-3.7-231F20?style=flat&logo=apachekafka" alt="Kafka">
  <img src="https://img.shields.io/badge/Vite-5-646CFF?style=flat&logo=vite" alt="Vite">
</p>

## 项目简介

**CS Interview** 是一个面向计算机专业求职者的 AI 模拟面试与学习平台：产品落地页 + 工作台、多轮对话 AI 面试官（八股追问 + 算法编程 + **真实沙箱判题**）、AI 面试报告、刷题中心（选择题 / 简答题 AI 评分 / 算法题判题 / 刷题记录）、错题本、知识点掌握度画像与 AI 周计划，并支持**简历驱动**的加权组卷与项目深挖面试。

后端为 **Spring Cloud 架构**：业务域合并为单体 **interview-app**（user / question / interview / plan 四个包域，按包即模块），与 **judge 判题服务**、**gateway 网关** 三个 Java 部署单元，通过 **Spring Cloud Gateway** 统一入口与鉴权、**OpenFeign + 静态 URL** 完成 interview-app 与 judge 之间的内部调用；容器内服务通过 **Docker Compose 服务名**互相访问，不使用注册中心。AI 能力独立为 **Python ai-service**（FastAPI + LangGraph 面试官 Agent，双 Agent 隔离 + 纯函数内容护栏），出题权留在 Java 侧、编排表达交给 AI 侧。所有 AI 能力基于 **BYOK（自带 API Key）**，系统不内置任何大模型 Key。

---

## 目录

- [系统架构](#系统架构)
- [部署模型：单实例面试运行时](#部署模型单实例面试运行时)
- [核心功能](#核心功能)
- [技术栈](#技术栈)
- [项目结构](#项目结构)
- [快速启动（Docker Compose 一键起）](#快速启动docker-compose-一键起)
- [本地开发模式（不打包镜像）](#本地开发模式不打包镜像)
- [测试](#测试)
- [API 概览](#api-概览)
- [常见问题](#常见问题)

---

## 系统架构

```
┌─────────────────────────────────────────────────────┐
│        Vue 3 + TypeScript + Element Plus             │
│      (Vite 5 · Monaco 编辑器 · ECharts · SSE 流式)    │
└─────────────────────┬───────────────────────────────┘
                      │ HTTP / REST / SSE（Nginx 反代 /api）
┌─────────────────────▼───────────────────────────────┐
│           interview-gateway :8080                    │
│  JWT 统一鉴权 · Redis 黑名单 · Lua 令牌桶限流          │
│  X-User-Id / X-Trace-Id 注入 · SSE 30min 专用路由     │
└──┬──────────────────────────────────┬────────────────┘
   │ http://interview-app:8081        │ http://interview-judge:8082
┌──▼──────────────────────────────┐ ┌▼──────────┐
│        interview-app :8081      │ │   judge   │
│  （四域按包拆分的业务单体）        │ │  :8082    │
│                                 │ │           │
│ user      注册登录/BYOK/简历OSS  │ │判题编排    │
│ question  题库/ES检索/刷题/错题本│ │go-judge   │
│ interview 会话/SSE/组卷/报告     │ │Kafka回传  │
│ plan      掌握度EMA/画像/周计划  │ │           │
└──┬──────────────────────────────┘ └────┬──────┘
   │                                     │
   │   OpenFeign 静态 URL + X-Internal-Token（judge 拉题、ai-service 回调）
   │   judge → http://interview-app:8081
   │   app   → http://interview-judge:8082 / http://ai-service:8000
   │   ai    → http://interview-app:8081
   │
┌──────────┐ ┌────────┐ ┌────────────┐ ┌─────────┐ ┌──────────────┐
│  MySQL   │ │ Redis  │ │ES 8.13+ik │ │ Kafka   │ │ go-judge     │
│  8.0     │ │ 8      │ │ 题目检索   │ │ 3.7     │ │ 沙箱 :5050    │
│ 22张表   │ │缓存/限流│ │ ik 分词    │ │异步事件  │ │ JDK17/Py3/Node│
└──────────┘ └────────┘ └────────────┘ └────┬────┘ └──────────────┘
┌────────────────────────────┐              │
│  ai-service :8000 (FastAPI) │◄──Kafka─────┘
│  LangGraph 15 节点面试官图   │
│  双 Agent（提问官/评分官）    │
│  内容护栏/评分/报告/周计划    │──► BYOK 任意 OpenAI 兼容大模型
└────────────────────────────┘
```

**关键链路：**
- **统一入口**：前端所有请求经 Gateway（JWT 解析 → Redis 黑名单校验 → 注入 `X-User-Id / X-User-Role / X-Trace-Id` 身份头 → Redis Lua 令牌桶限流：AI 接口 10 次/分钟、普通接口 60 次/分钟），下游服务只信网关头
- **服务间调用**：interview-app ↔ judge 使用 OpenFeign + 静态 URL（Compose 内为 Docker DNS 服务名）；app → ai-service 使用 RestClient / JDK HttpClient（SSE 强制 HTTP/1.1，规避 uvicorn h2c 问题）；内部接口统一携带 `X-Internal-Token` 共享密钥，ai-service 仅内网可达
- **面试编排链路**：interview 按弱项优先 / 简历加权组卷（出题权在 Java 侧）→ ai-service LangGraph 15 节点面试官图（开场自我介绍 → 八股问答 → 算法编程 → 收尾；含 `wait_user / wait_code / duplicate_message` 挂起点），提问官与评分官双 Agent 隔离，纯函数推进分数归一、评分越界、rubric 泄漏与追问证据审计；报告总分/四维分/逐题分由结构化评分确定性复算并返回评分依据 → SSE 事件透传前端（stage / token / message_done / interrupt / judge_update / final）
- **判题链路**：算法代码提交 → judge 服务 → go-judge 沙箱（题目代码三段拼接：prelude + 用户代码 + driver，隐藏用例不下发前端）→ Kafka 异步回传 → AI 面试官点评后继续面试
- **异步 AI 链路**：简历上传 → OSS → Kafka `ai.resume.parse` → 结构化解析回调落库；面试结束 → Kafka `ai.report.generate` → 四维报告生成
- **全链路追踪**：Gateway 生成 `X-Trace-Id` → 各服务 MDC 日志 → OpenFeign / httpx 透传

**Kafka 可靠性语义：**
- 消费失败按有限次指数退避重试；耗尽的原始消息进入 `<topic>.dlq`，DLQ 发布成功后才提交 offset
- Python 消费端可通过 `KAFKA_CONSUMER_MAX_ATTEMPTS` / `KAFKA_RETRY_BACKOFF_SECONDS` 调整重试
- Java 消费端统一使用 `DefaultErrorHandler + DeadLetterPublishingRecoverer`；业务失败必须抛出，禁止 `finally { ack }`
- 判题结果先落 `judge_task`（含 `failed_case`），再同步发布 Kafka；发布失败时重投从数据库重建事件
- 报告生成请求以 `interview_report` 为 outbox：Kafka 确认后才写 `generation_dispatched_at`，未确认记录由定时 relay 指数退避重投，应用重启后继续恢复
- 行为事件以 `event_key` 唯一键幂等落库；消息落库与派发使用唯一键保证断线重试幂等
- 全新部署由 `docker/mysql/init/01-schema.sql` 一次性创建完整 schema；项目不提供存量数据库升级路径

**Kafka Topic 一览：**

| Topic | 生产 → 消费 | 用途 |
|-------|------------|------|
| `ai.resume.parse` | interview-app(user) → ai-service | 简历结构化解析（技能标签 / 项目亮点 / 教育背景） |
| `ai.report.generate` | interview-app(interview) → ai-service | 四维面试报告生成 |
| `ai.quiz.evaluate` | interview-app(question) → ai-service | 简答题 AI 评分 |
| `ai.quiz.result` | ai-service → interview-app(question) | 评分结果回写（前端轮询） |
| `judge.task.submit` | interview-judge → interview-judge | 判题任务执行（服务内自产自销，消费后调 go-judge） |
| `judge.result` | interview-judge → interview-app(interview / plan) | 判题结果回传面试点评与掌握度 |
| `plan.behavior.event` | interview-app(question / interview) → interview-app(plan) | 刷题 / 面试 / 判题行为事件，驱动掌握度 EMA |

消费组按服务隔离：`interview-app`（默认）、`interview-service`、`question-service`、`plan-service`、`judge-service`、`ai-service`（ai-service 内每个 Topic 独立 consumer task）。

## 部署模型：单实例面试运行时

`interview-app` 是**单写者服务**，不支持水平扩容或自动扩缩容。SSE Emitter 注册表、同一会话的串行队列、上游 AI 流取消机制均为进程内状态；Gateway 使用静态地址指向唯一实例。

- 实例重启会断开正在进行的 SSE，客户端按 1s/2s/4s/8s/15s 退避重连。
- 已完成消息从 MySQL 回放，面试阶段与 Agent 状态从 Redis LangGraph checkpoint 恢复。
- 用户发言使用客户端 `requestId` 和数据库唯一键保证断线重试幂等。
- 已落库但未完成派发的回答会在恢复任务中检查 AI checkpoint：未处理则重新派发，已处理则回写完成状态。
- 未完成的 token 片段不会回放；重启瞬间的 AI 回复可能出现一次重驱动。

不要通过 Nginx Sticky Session、增加 app 副本或给 Kafka consumer 动态设置实例级 group 来伪装多实例支持。需要零中断发布或多实例 SSE 时，必须另行实现 Redis 事件分发、分布式会话锁和流所有权迁移。

---

## 核心功能

### 1. AI 模拟面试
- LangGraph 状态图编排：**开场自我介绍 → 八股问答（可追问）→ 算法编程 → 收尾语**，阶段自动推进
- **SSE 流式对话**，打字机输出；断线重连自动恢复图状态（re-drive）
- 弱项优先组卷（`weakRatio` 默认 0.6，从低掌握度知识点抽题）；简历存在时自动切换**加权组卷 + 项目深挖面**（亮点数决定项目题量）
- 面试结束自动生成四维报告（雷达图展示）

### 2. LeetCode 式算法判题
- **go-judge 沙箱**真实执行（时间/内存受限，privileged 隔离），支持 Java 17 / Python 3 / Node.js
- 题目代码三段拼接（框架 prelude + 用户代码 + 测试 driver），LeetCode 热题 100 全量 100 道
- 判题结果 AC / WA / TLE / MLE / CE，通过用例数、耗时、内存峰值；CE 时友好提示；隐藏用例输入输出不下发前端
- 面试间内嵌 Monaco 编辑器直接提交，判完 AI 点评

### 3. 智能刷题与错题本
- 选择题：提交即时判分 + 解析
- 简答题：AI 评分（命中考点 / 遗漏考点 / 提升建议），Kafka 异步评分 + 前端轮询
- 刷题记录：按类型 / 结果分页回看，支持从记录跳转原题复习
- 错题本：自动收录错题，按错误类型筛选，复习打卡
- 题目纠错：用户提交纠错 → 管理员按题目维度处理

### 4. 题库与知识树
- **LeetCode 热题 100**（带难度与算法标签）、**590 道选择 / 简答八股题**（后端 / 前端 / 算法 / 测试运维四大方向）
- 四棵知识点树（算法 / 后端 / 前端 / 测试运维），题目关联知识点
- Elasticsearch + ik 分词全文检索

### 5. 简历驱动
- 上传 PDF / DOCX → OSS 存储（MD5 去重）→ AI 结构化解析（技能标签、项目亮点、教育背景）
- 解析结果可人工修正、多份简历互斥激活
- 创建面试时一键开启简历模式：技能加权组卷 + 项目深挖

### 6. 学习画像与周计划
- 刷题 / 判题 / 面试行为事件 → 知识点掌握度 EMA 模型
- 学习仪表盘：刷题天数、正确率趋势、面试平均分、薄弱点 Top N
- AI 生成周计划（按目标岗位与 deadline），计划项打卡

### 7. BYOK API Key 管理
- 支持从服务端平台目录选择 deepseek / 阿里云百炼 / moonshot / 智谱 / openai / 硅基流动
- Key 服务端 AES 加密落库，前端仅脱敏回显；请求级注入，不落日志
- 一键连通性测试（延迟 + token 消耗）、近 30 天按 Key / 按日用量统计
- 平台目录接口只下发平台与对应 Base URL；模型名完全由用户填写，Base URL 仅只读展示
- 平台目录配置在 `application.yml`，应用启动时校验并加载，修改后需要重启服务

### 8. 产品落地页
- `/` 产品落地页：未登录可浏览能力介绍、使用流程与评分报告示例，登录后直达工作台；登录态路由守卫 + 站内 redirect 校验

---

## 技术栈

### 后端（Java 微服务）
| 技术 | 版本 | 用途 |
|------|------|------|
| Spring Boot | 3.2.5 | 应用框架（父 POM 统一版本管理） |
| Spring Cloud | 2023.0.1 | Spring Cloud Gateway / OpenFeign |
| Spring Security Crypto + JJWT | 0.12.6 | JWT 签发与校验（access 2h / refresh 7d）+ BCrypt 密码哈希 |
| MyBatis-Plus | 3.5.5 | ORM / MySQL 操作 |
| Spring Data Redis | - | 缓存 / Token 黑名单 / Lua 限流 |
| Elasticsearch Java Client | - | 题目全文检索（ik 分词，ES 8.13.4；不可用时降级 MySQL） |
| Spring Kafka | - | 异步事件（简历解析、判题回传、报告生成） |
| MapStruct | 1.5.x | 对象映射 |
| Alibaba OSS | - | 简历文件存储 |
| Apache PDFBox + POI | - | 简历 PDF / DOCX 文本提取（解析前处理） |
| JUnit 5 + Spring Boot Test | - | 幂等 / 消费者 / 掌握度等服务端单测 |

### AI 服务（Python）
| 技术 | 用途 |
|------|------|
| FastAPI + Uvicorn | AI 服务 HTTP 框架（SSE 流式） |
| LangGraph 1.1.10 | 面试官 Agent 状态图编排（checkpoint 持久化于 Redis） |
| LangChain-OpenAI | OpenAI 兼容协议接入各家大模型 |
| aiokafka | 异步事件消费（解析 / 报告 / 评分） |
| redis-py | 面试会话 checkpoint / 短期缓存 |
| httpx | 回调 Java 内部接口（HTTP/1.1） |
| pytest + pytest-asyncio | 护栏 / 路由 / 图执行 / Kafka 单测 |

### 前端
| 技术 | 版本 | 用途 |
|------|------|------|
| Vue 3 | 3.5（Composition API + `<script setup>`） | 前端框架 |
| TypeScript | 5.6 | 类型安全 |
| Vite | 5.x | 构建工具（dev proxy 指向网关） |
| Element Plus | 2.x | UI 组件库 |
| Monaco Editor | - | 代码编辑器（刷题 / 面试编程） |
| ECharts | 5.x | 雷达图 / 仪表盘可视化 |
| Pinia / Vue Router / Axios | - | 状态 / 路由 / 请求 |
| marked + DOMPurify | - | 报告 Markdown 渲染与 XSS 清洗 |
| SSE | - | 面试对话流式渲染 |

### AI 模型（BYOK，预置平台）
| 平台 | 说明 |
|------|------|
| deepseek / 百炼 / moonshot / 智谱 / openai / 硅基流动 | 用户自带 Key；从服务端平台目录选择，Base URL 只读展示并由服务端解析，模型名由用户自行填写 |

### 数据库 & 中间件
| 组件 | 用途 |
|------|------|
| MySQL 8.0 | 业务数据（22 张表） |
| Redis 8 | 缓存 / Token 黑名单 / 限流 / LangGraph checkpoint（依赖内置 RediSearch/RedisJSON，必须 8.x） |
| Elasticsearch 8.13 + ik | 题目检索 |
| Kafka 3.7（KRaft） | 异步事件解耦 |
| go-judge 1.13 | 判题沙箱（privileged，内存受限） |

---

## 项目结构

```
cs-interview/
├── backend/                              # Maven 多模块（父 POM 统一版本）
│   ├── interview-common/                 # 公共组件 + 共享数据类（DTO/VO/Entity/消息事件契约）
│   │   └── com.csinterview.common.pojo
│   ├── interview-gateway/                # 网关 :8080
│   │   └── filter/                       # JWT 认证（优先）→ Redis 黑名单 → Lua 限流 → 身份头注入
│   ├── interview-app/                    # 业务单体 :8081（四域按包拆分，域间本地注入）
│   │   ├── user/                         # 注册登录 / 用户资料 / BYOK Key / 简历(OSS+Kafka)
│   │   ├── question/                     # 题库 / ES 检索 / 刷题评分 / 错题本 / 知识树 / 组卷
│   │   ├── interview/                    # 会话 CRUD / SSE 桥接 / 组卷 / 报告 / 断线重连
│   │   ├── plan/                         # 掌握度 EMA / 画像 / 仪表盘 / AI 周计划
│   │   └── src/test/                     # SSE 幂等 / 判题消费 / 报告 outbox / 掌握度 / 刷题判分等单测
│   ├── interview-judge/                  # 判题 :8082（独立进程：沙箱隔离 + 独立扩缩容）
│   │   ├── judge/                        # 判题编排 / go-judge 客户端 / Kafka 回传消费
│   │   └── src/test/                     # 判题任务消费 / 提交编排等单测
│   └── pom.xml
│
├── ai-service/                           # Python AI 服务 :8000
│   ├── app/
│   │   ├── interview/                    # LangGraph 15 节点面试图（graph/nodes/state/context/prompts/guards）
│   │   ├── main.py                       # 生产入口路由（/health /ai/**）
│   │   ├── llm.py                        # BYOK 四要素请求级注入（contextvar + 客户端缓存）
│   │   ├── internal.py                   # 回调 Java 内部接口（Key 解析 / 用量回传）
│   │   ├── kafka_io.py                   # aiokafka 多 Topic 消费者（独立 task + 手动提交 + DLQ）
│   │   ├── prompt_safety.py              # 不可信数据隔离 + 提示词注入特征检测
│   │   ├── llm_output.py                 # LLM 结构化输出字段类型收敛
│   │   ├── scoring_audit.py              # 逐题评分 → 总分 / 四维分确定性复算
│   │   ├── report_generate.py            # P5 面试报告生成
│   │   ├── quiz_evaluate.py              # P6 简答评分
│   │   ├── plan_generate.py              # P8 周计划生成
│   │   ├── resume_parse.py               # P10 简历结构化解析
│   │   ├── schemas/                      # HTTP 请求契约（聊天/刷题/面试/计划）
│   │   └── config.py                     # Pydantic 配置（本地 .env + 环境变量）
│   ├── evaluation/                       # 评分基准（golden_set / 人工分 / run_benchmark / results）
│   ├── scripts/gen_code_meta.py          # LeetCode 代码脚手架生成管线（LLM + 沙箱验证）
│   ├── tests/                            # 护栏 / 路由 / 全图与生命周期 / Kafka 等 23 个测试文件
│   └── requirements.txt
│
├── frontend/                             # Vue 3 + TS 前端
│   ├── nginx.conf                        # SPA 回退 + /api 反代 + SSE 禁缓冲（30min）
│   └── src/
│       ├── views/                        # Landing/Login/Register/Dashboard/InterviewList/
│       │                                 # InterviewRoom/QuestionBank/Practice/QuizRecords/
│       │                                 # Resume/StudyCenter/Profile
│       ├── components/                   # 业务组件（报告弹窗等）
│       ├── composables/                  # 组合式逻辑
│       ├── stores/                       # Pinia
│       ├── api/                          # Axios 封装 + 拦截器（刷新 / 登出）
│       ├── sse.ts                        # fetch 版 SSE 客户端（Authorization + 首字节超时）
│       ├── types.ts                      # 前端类型（会话 / 报告 / SSE 事件）
│       ├── utils/                        # Monaco/ECharts 懒加载、代码草稿、AI 就绪判断等
│       ├── constants/                    # 共享常量
│       └── router/                       # 路由 + 登录守卫 + redirect 安全校验
│
├── docker/                               # 容器化部署
│   ├── docker-compose.yml                # 全家桶编排（11 个服务）
│   ├── java-service.Dockerfile           # 三个 Java 服务统一镜像（ARG SERVICE 选模块）
│   ├── ai-service.Dockerfile             # Python 3.11 + FastAPI 镜像
│   ├── frontend/Dockerfile               # Node 20 构建 + Nginx 托管
│   ├── mysql/init/                       # 建表 + 题库数据 SQL（首次启动自动执行，01~05）
│   ├── es/                               # ES+ik 镜像 / question 索引初始化
│   ├── go-judge/Dockerfile               # 判题沙箱镜像（补 JDK17 / Python3 / Node）
│   └── .env.example                      # 环境变量模板
│
├── scripts/                              # 数据生成管线
│   ├── gen_knowledge_sql.py              # 知识树 → SQL
│   ├── gen_question_sql.py               # LeetCode 热题 100 → SQL
│   ├── gen_quiz_sql.py                   # 八股题库 → SQL
│   ├── gen_code_meta_sql.py              # 代码脚手架 → SQL
│   ├── data/                             # 生成源数据（JSON）
│   └── out/                              # 生成产物
│
└── README.md
```

---

## 快速启动（Docker Compose 一键起）

### 前置条件
- Docker + Docker Compose v2
- 机器内存 ≥ 8G（建议 16G），磁盘剩余 10G+
- 一个你自己的大模型 API Key（如 DeepSeek，用于 AI 功能）

### 步骤

```bash
# 1. 配置环境变量（默认值即可跑通，生产环境请替换全部密钥）
cd docker
cp .env.example .env

# 2. 一键构建并启动全家桶（5 中间件 + 3 Java 服务 + ai-service + 前端 + es-init 初始化任务）
docker compose up -d --build

# 3. 等待全部 healthy（首次构建 20~60 分钟：容器内编译 3 个 Java 服务 + 前端构建）
docker compose ps

# 4. 打开 http://localhost:8088
#    首页为产品落地页，注册 / 登录后进入工作台（数据库不预置账号）
#    管理员功能（题目管理 / 纠错处理）需手动将 user.role 置 1，重新登录生效
```

说明：
- MySQL 首次启动自动执行 `docker/mysql/init/` 全量 DDL + 题库数据导入（01-schema / 02-knowledge-tree / 03-leetcode-hot100 / 04-quiz / 05-code-meta）；ES 由 `es-init` 一次性任务自动创建 ik 索引，无需手动执行
- Redis 必须使用 8.x：LangGraph checkpoint（`AsyncRedisSaver`）依赖内置 RediSearch/RedisJSON 模块，7.x 官方镜像会启动失败
- go-judge 以 privileged 运行（沙箱隔离必需），内置 JDK17 / Python3 / Node 三种语言
- 宿主机端口：MySQL 3306 / Redis 6379 / ES 9200 / Kafka **29092**（容器内 9092）/ go-judge 5050 / 前端 8088（可用 `FRONTEND_PORT` 覆盖）
- Java 服务通过 Docker Compose 服务名和静态 URL 互通，无需额外部署注册中心
- 前端 Nginx 已配置 SSE 专用 location（禁缓冲 + 30 分钟超时），面试间 token 流正常打字机输出
- AI 功能需登录后在「个人中心 → API Key 管理」添加自己的 Key 并测试通过
- 简历功能需自配阿里云 OSS（不配置不影响其他功能），教程见下文「简历功能 OSS 配置（可选）」

---

## 简历功能 OSS 配置（可选）

简历上传与解析依赖阿里云 OSS 存储文件；不配置则**简历相关功能不可用，其余功能全部正常**。配置约需 10 分钟，个人实名用户有免费额度。

### 1. 创建 Bucket
1. 登录 [阿里云 OSS 控制台](https://oss.console.aliyun.com)（首次使用需开通对象存储服务）
2. 创建 Bucket：名称自定义（全局唯一）、地域任选（如华南-深圳 `oss-cn-shenzhen`）、**读写权限选"私有"**，其余默认

### 2. 创建 AccessKey（推荐 RAM 子账号）
1. 进入 [RAM 访问控制台](https://ram.console.aliyun.com) → 用户 → 创建用户，勾选"OpenAPI 调用访问"
2. 为该用户授予 `AliyunOSSFullAccess` 权限（追求最小权限可只授予该 Bucket 的读写策略）
3. 保存 **AccessKey ID** 和 **AccessKey Secret**（Secret 仅创建时显示一次，丢了只能重新创建）

### 3. 填写配置并生效
编辑 `docker/.env`，填入四项：

```ini
OSS_ENDPOINT=https://oss-cn-shenzhen.aliyuncs.com   # 与 Bucket 地域一致
OSS_ACCESS_KEY_ID=LTAI...                            # 你的 AccessKey ID
OSS_ACCESS_KEY_SECRET=...                            # 你的 AccessKey Secret
OSS_BUCKET=你的 Bucket 名称
```

重启业务服务使配置生效：

```bash
docker compose up -d interview-app
```

### 4. 验证
前端「简历管理」页上传 PDF / DOCX（≤10MB）→ 状态变为解析完成、能看到技能标签即成功。

> 安全提示：AccessKey 等同于你的 OSS 账户凭证，只写在本地 `.env`（已被 .gitignore 忽略），切勿提交仓库或分享给他人。

---

## 本地开发模式（不打包镜像）

中间件用 Compose 起，Java / 前端在 IDE 与 dev server 跑，适合改代码调试。

```bash
# 1. 只起中间件
cd docker && docker compose up -d mysql redis es es-init kafka go-judge

# 2. ai-service（:8000）
cd ai-service
cp .env.example .env
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8000
# 本地配置写入 .env（已 gitignore）；INTERNAL_TOKEN 必须与 Java 侧一致
# 直连 Compose 中间件时：KAFKA_ADDR=127.0.0.1:29092，REDIS_URL 必须使用 db 0
# 容器运行时由 docker/.env 经 Compose 注入，不读取 ai-service/.env

# 3. Java 服务（IDE 或命令行，网关与 Feign 使用静态 URL 转发）
cd backend
mvn -DskipTests package
# interview-app（8081）/ interview-gateway（8080）/ interview-judge（8082）；
# 环境相关项为裸占位符，
# 本机开发在 src/main/resources/application-dev.yml 供值（已 gitignore，需自行创建）：
#   MYSQL_URL / MYSQL_USERNAME / MYSQL_PASSWORD / KAFKA_ADDR
#   REDIS_HOST / REDIS_PORT / REDIS_PASSWORD / ES_URIS / ES_PASSWORD
#   JWT_SECRET / BYOK_AES_KEY / INTERNAL_TOKEN / GOJUDGE_ADDR(judge) / OSS_*(可选)
#   APP_SERVICE_URL / JUDGE_SERVICE_URL / AI_SERVICE_URL（跨主机联调时覆盖，默认回环地址）

# 4. 前端 dev server（:5173，/api 代理见 vite.config.ts）
cd frontend
npm install
npm run dev
```

端口速查：网关 **8080**（唯一 API 入口）｜前端 5173(dev) / 8088(compose)｜ai-service 8000｜go-judge 5050。

---

## 测试

```bash
# Java：12 个服务端单测（SSE 幂等 / 用户发言恢复 / 判题消费 / 报告 outbox 投递 /
# 报告落库 / 掌握度幂等 / 计划删除 / 简答评分消费 / 刷题判分 / 模型目录）
cd backend
mvn test

# Python：23 个测试文件（护栏 / 路由 / 全图与生命周期 / 提示词安全 / 结构化输出 /
# 评分审计 / Kafka 消费 / 内部回调）
cd ai-service
pip install pytest pytest-asyncio
pytest tests
```

`ai-service/tests/smoke_live.py` 为需要真实模型 Key 的联调冒烟脚本，默认不随 `pytest tests` 执行。

### AI 评分质量证据

- 固定基准集：`ai-service/evaluation/golden_set.json`，20 道题覆盖优秀、合格、背诵式、概念错误、空答和提示词注入。
- 人工基准：`ai-service/evaluation/human_scores.csv`，要求两名评审独立打分，分歧大时记录仲裁分。
- 重复一致性：同一 Prompt、规则版本和答案重复调用，输出单题标准差、`±0.5`/`±1.0` 稳定率、区间命中率与人工 MAE。
- 可复算报告：报告总分为 `round(Σ(题目分×权重)/Σ权重×10)`，编码题权重 `1.5`、其他题 `1.0`；追问只计该题最后一次作答。前端报告展示每题权重、维度分与贡献度。

```powershell
cd ai-service
python evaluation/run_benchmark.py --validate-only
$env:EVAL_API_KEY="..."
$env:EVAL_BASE_URL="https://api.deepseek.com"
$env:EVAL_MODEL="deepseek-chat"
python evaluation/run_benchmark.py --repeats 3
```

人工评分尚未全部填写时，报告状态为 `CALIBRATION_PENDING`；不会把“规则区间命中”冒充为“人工校准通过”。

已留档一组本地 `qwen2.5:3b` 的 20 题 × 3 次实测：调用成功率 95.0%、区间命中率 40.4%、单题标准差均值 0.462、重复分差 ≤1 分比例 77.2%，因此门槛未通过。该结果用于验证评测闭环和暴露小模型缺陷，不代表用户 BYOK 模型的质量；详见 `ai-service/evaluation/results/benchmark-qwen25-3b.md`。

MySQL schema 由 `docker/mysql/init/01-schema.sql` 一次性创建，其中已包含报告评分依据字段。

---

## API 概览

所有请求经网关 `http://localhost:8080` 转发，统一响应体 `{code, message, data}`；服务间内部接口（`/internal/**`）不走网关。

### 认证与用户（interview-app · user 域）
| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /api/auth/register | 注册 |
| POST | /api/auth/login | 登录（返回 access/refresh token） |
| POST | /api/auth/refresh | 刷新 token |
| POST | /api/auth/logout | 登出（需 Authorization；access/refresh Token 进 Redis 黑名单） |
| GET/PUT | /api/user/me | 当前用户信息 / 更新资料 |
| GET/POST/PUT/DELETE | /api/keys | BYOK Key 管理（CRUD，脱敏回显） |
| GET | /api/keys/catalog | 平台目录（平台与对应 Base URL） |
| POST | /api/keys/{id}/test | Key 连通性测试 |
| GET | /api/keys/usage | 近 N 天用量统计 |
| POST/GET | /api/resumes | 简历上传（PDF/DOCX ≤10MB）/ 列表 |
| GET/PUT/DELETE | /api/resumes/{id} | 详情 / 修正解析结果 / 删除 |
| POST | /api/resumes/{id}/reparse | 重新解析 |
| PUT | /api/resumes/{id}/activate | 设为生效简历 |

### 题库与刷题（interview-app · question 域）
| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /api/questions | 分页列表（type/岗位/难度/知识点/keyword 走 ES） |
| GET | /api/questions/search | 关键词检索（ES） |
| GET | /api/questions/{id} | 详情（算法题含 sample 用例与 starter 代码） |
| GET | /api/questions/random | 组卷（弱项优先 / 简历加权 / 纯随机） |
| GET | /api/kp/tree | 知识点树 |
| POST | /api/quiz/submit/objective | 选择题提交（同步判分） |
| POST | /api/quiz/submit/essay | 简答题提交（异步 AI 评分） |
| GET | /api/quiz/evaluation/{id} | 轮询评分结果 |
| GET | /api/quiz/records | 刷题记录分页（按类型 / 结果） |
| GET | /api/quiz/stats | 刷题统计 |
| GET | /api/wrong-book | 错题本列表 |
| POST | /api/wrong-book/{id}/review | 错题复习打卡 |
| POST | /api/questions/{questionId}/corrections | 提交题目纠错 |
| GET | /api/questions/{questionId}/corrections/mine | 我的纠错记录 |
| GET | /api/questions/{questionId}/corrections | 管理员按题目查看纠错（可按状态筛选） |
| POST | /api/questions/{questionId}/corrections/{correctionId}/handle | 管理员处理纠错（采纳 / 驳回） |
| GET/PUT/DELETE | /api/admin/questions/{id} | 题目管理：详情 / 编辑 / 删除 |
| PUT | /api/admin/questions/{id}/online | 题目上架 |
| PUT | /api/admin/questions/{id}/offline | 题目下架 |

### 判题（judge 服务）
| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /api/judge/submissions | 提交判题（排队即返回 submissionNo） |
| GET | /api/judge/submissions/{submissionNo} | 查询结果（AC/WA/TLE/MLE/CE + 用例详情） |
| GET | /api/judge/submissions | 提交记录分页 |

### 模拟面试（interview-app · interview 域）
| 方法 | 路径 | 说明 |
|------|------|------|
| POST/GET | /api/interviews | 创建面试（可开简历模式）/ 历史列表 |
| GET | /api/interviews/{id} | 会话详情（消息回放，用于断线重连） |
| GET | /api/interviews/{id}/stream | **SSE** 对话流（stage/token/message_done/interrupt/judge_update/final） |
| POST | /api/interviews/{id}/messages | 用户发言（`requestId + content` 幂等提交，AI 回复经 SSE 推送） |
| POST | /api/interviews/{id}/code-submit | 算法环节提交代码（转 judge，AI 点评后继续） |
| POST | /api/interviews/{id}/end | 结束面试（进入收尾 + 报告生成） |
| GET | /api/interviews/{id}/report | 面试报告（轮询） |
| GET | /api/interviews/stats | 面试统计（场次/平均分/雷达历史） |

### 学习中心（interview-app · plan 域）
| 方法 | 路径 | 说明 |
|------|------|------|
| GET/PUT | /api/profile | 目标岗位 / deadline / 自评水平 |
| GET | /api/dashboard | 学习仪表盘（掌握度/薄弱点/强项） |
| POST | /api/plans/generate | AI 生成周计划 |
| GET | /api/plans/{id} | 计划详情（plan_item 树） |
| POST | /api/plans/{id}/items/{itemId}/check | 计划项打卡 |
| DELETE | /api/plans/{id} | 删除计划 |

> 内部接口：`/internal/**`（Key 解析、简历解析结果回调、判题用例拉取、报告落库等）仅内网可达，需 `X-Internal-Token`。

---

## 常见问题

- **ai-service 启动报 RedisCheckpoint 相关错误**：LangGraph `AsyncRedisSaver` 需要 RediSearch/RedisJSON，请确认使用 Redis 8.x 且连接 db 0。
- **ES 未启动 / 连不上**：题目检索自动降级 MySQL，不影响登录、刷题与面试；`es-init` 会幂等创建索引，待 ES healthy 后重建即可。
- **AI 接口提示未配置 Key**：所有 AI 能力走 BYOK，登录后在「个人中心 → API Key 管理」添加并测试连通。
- **简历上传失败**：先确认 `docker/.env` 四项 OSS 配置并重启 `interview-app`；未配置不影响其他功能。
- **面试 SSE 中途断开**：前端按 1s / 2s / 4s / 8s / 15s 退避重连；已完成消息从 MySQL 回放，进行中的阶段从 Redis checkpoint 恢复。
- **返回 429**：网关按用户维度限流（AI 接口 10 次/分钟、普通接口 60 次/分钟），按响应头 `Retry-After` 等待后重试。
- **端口冲突**：前端对外端口用 `FRONTEND_PORT` 覆盖；中间件端口映射见 `docker/docker-compose.yml`。

---

## 开源协议

本项目仅供学习和个人使用。

---

## 作者

- **Hazard-lzx** - [GitHub](https://github.com/Hazard-lzx)
