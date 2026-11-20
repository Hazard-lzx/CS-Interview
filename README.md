# CS Interview · AI 模拟面试与学习平台

<p align="center">
  <img src="https://img.shields.io/badge/Spring%20Cloud-2023.0.1-6DB33F?style=flat&logo=spring" alt="Spring Cloud">
  <img src="https://img.shields.io/badge/Spring%20Boot-3.2.5-6DB33F?style=flat&logo=springboot" alt="Spring Boot">
  <img src="https://img.shields.io/badge/Java-17-ED8B00?style=flat&logo=openjdk" alt="Java">
  <img src="https://img.shields.io/badge/Python-3.11-3776AB?style=flat&logo=python" alt="Python">
  <img src="https://img.shields.io/badge/FastAPI-0.115-009688?style=flat&logo=fastapi" alt="FastAPI">
  <img src="https://img.shields.io/badge/LangGraph-1.1-1C3C3C?style=flat&logo=langchain" alt="LangGraph">
  <img src="https://img.shields.io/badge/Nacos-2.3-FF6A00?style=flat&logo=alibabacloud" alt="Nacos">
  <img src="https://img.shields.io/badge/go--judge-1.13-00ADD8?style=flat&logo=go" alt="go-judge">
  <img src="https://img.shields.io/badge/Vue%203-4FC08D?style=flat&logo=vuedotjs" alt="Vue 3">
  <img src="https://img.shields.io/badge/TypeScript-5-3178C6?style=flat&logo=typescript" alt="TypeScript">
  <img src="https://img.shields.io/badge/MySQL-8.0-4479A1?style=flat&logo=mysql" alt="MySQL">
  <img src="https://img.shields.io/badge/Redis-7-DC382D?style=flat&logo=redis" alt="Redis">
  <img src="https://img.shields.io/badge/Elasticsearch-8.x-005571?style=flat&logo=elasticsearch" alt="Elasticsearch">
  <img src="https://img.shields.io/badge/Kafka-3.7-231F20?style=flat&logo=apachekafka" alt="Kafka">
  <img src="https://img.shields.io/badge/Vite-5-646CFF?style=flat&logo=vite" alt="Vite">
</p>

## 项目简介

**CS Interview** 是一个面向计算机专业求职者的 AI 模拟面试与学习平台：多轮对话 AI 面试官（八股追问 + 算法编程 + **真实沙箱判题**）、AI 面试报告、刷题中心（选择题 / 简答题 AI 评分 / 算法题判题）、错题本、知识点掌握度画像与 AI 周计划，并支持**简历驱动**的加权组卷与项目深挖面试。

后端为 **Spring Cloud 微服务架构**：按业务域拆分为 gateway / user / question / interview / judge / plan 六个 Java 服务，通过 **Spring Cloud Gateway** 统一入口与鉴权、**Nacos** 注册发现、**OpenFeign** 服务间调用；AI 能力独立为 **Python ai-service**（FastAPI + LangGraph 面试官 Agent），出题权留在 Java 侧、编排表达交给 AI 侧。所有 AI 能力基于 **BYOK（自带 API Key）**，系统不内置任何大模型 Key。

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
└──┬──────────┬──────────┬──────────┬──────────┬──────┘
   │ lb://    │ lb://    │ lb://    │ lb://    │ lb://
┌──▼─────┐ ┌──▼──────┐ ┌─▼────────┐ ┌▼────────┐ ┌▼──────────┐
│  user  │ │question │ │interview │ │  judge  │ │   plan    │
│ :8081  │ │ :8082   │ │ :8083    │ │ :8084   │ │  :8085    │
│        │ │         │ │          │ │         │ │           │
│ 注册登录│ │题库/刷题 │ │会话/SSE  │ │判题编排  │ │掌握度 EMA │
│ BYOK   │ │ES 检索  │ │组卷/报告 │ │go-judge │ │画像/周计划 │
│ 简历OSS│ │错题本   │ │断线重连  │ │Kafka回传│ │仪表盘     │
└──┬─────┘ └──┬──────┘ └────┬─────┘ └────┬────┘ └─────┬─────┘
   │          │             │            │            │
   │     OpenFeign + X-Internal-Token 内部鉴权            │
   │                                                     │
┌──▼─────────▼─────────────▼────────────▼─────────────▼──┐
│           Nacos 注册中心 :8848/9848                      │
└────────────────────────────────────────────────────────┘
┌──────────┐ ┌────────┐ ┌────────────┐ ┌─────────┐ ┌──────────────┐
│  MySQL   │ │ Redis  │ │Elastic-    │ │ Kafka   │ │ go-judge     │
│  8.0     │ │ 7      │ │search 8+ik │ │ 3.7     │ │ 沙箱 :5050    │
│ 20张表   │ │缓存/限流│ │题目检索     │ │异步事件  │ │ JDK17/Py3/Node│
└──────────┘ └────────┘ └────────────┘ └────┬────┘ └──────────────┘
┌────────────────────────────┐              │
│  ai-service :8000 (FastAPI) │◄──Kafka─────┘
│  LangGraph 面试官 Agent 图   │
│  简答评分/报告/周计划/简历解析│──► BYOK 任意 OpenAI 兼容大模型
└────────────────────────────┘
```

**关键链路：**
- **统一入口**：前端所有请求经 Gateway（JWT 解析 → Redis 黑名单校验 → 注入 `X-User-Id / X-User-Role / X-Trace-Id` 身份头 → Redis Lua 令牌桶限流：AI 接口 10 次/分钟、普通接口 60 次/分钟），下游服务只信网关头
- **服务间调用**：OpenFeign（Nacos 负载均衡）+ `X-Internal-Token` 共享密钥；ai-service 仅内网可达
- **面试编排链路**：interview 按弱项优先 / 简历加权组卷（出题权在 Java 侧）→ ai-service LangGraph 面试官图（开场 → 八股追问 → 算法编程 → 收尾）→ SSE 事件透传前端（stage / token / message_done / interrupt / judge_update / final）
- **判题链路**：算法代码提交 → judge 服务 → go-judge 沙箱（题目代码三段拼接：prelude + 用户代码 + driver，隐藏用例不下发前端）→ Kafka 异步回传 → AI 面试官点评后继续面试
- **异步 AI 链路**：简历上传 → OSS → Kafka `ai.resume.parse` → 结构化解析回调落库；面试结束 → Kafka `ai.report.generate` → 四维报告生成
- **全链路追踪**：Gateway 生成 `X-Trace-Id` → 各服务 MDC 日志 → OpenFeign / httpx 透传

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
- 错题本：自动收录错题，按错误类型筛选，复习打卡

### 4. 题库与知识树
- **LeetCode 热题 100**（带难度与算法标签）、**500+ 道八股题**（后端 / 前端 / 算法 / 测试运维四大方向）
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
- 支持多平台：deepseek / 阿里云百炼 / moonshot / 智谱 / openai / 硅基流动 / 自定义 OpenAI 兼容地址
- Key 服务端 AES 加密落库，前端仅脱敏回显；请求级注入，不落日志
- 一键连通性测试（延迟 + token 消耗）、近 30 天按 Key / 按日用量统计

---

## 技术栈

### 后端（Java 微服务）
| 技术 | 版本 | 用途 |
|------|------|------|
| Spring Boot | 3.2.5 | 应用框架（父 POM 统一版本管理） |
| Spring Cloud | 2023.0.1 | 微服务治理（Gateway / OpenFeign / LoadBalancer） |
| Spring Cloud Alibaba | 2023.0.1.2 | Nacos 注册发现 |
| Spring Security + JJWT | 0.12.6 | JWT 签发与校验（access 2h / refresh 7d） |
| MyBatis-Plus | 3.5.5 | ORM / MySQL 操作 |
| Spring Data Redis | - | 缓存 / Token 黑名单 / Lua 限流 |
| Spring Data Elasticsearch | - | 题目全文检索（ik 分词） |
| Spring Kafka | - | 异步事件（简历解析、判题回传、报告生成） |
| MapStruct | 1.5.x | 对象映射 |
| Alibaba OSS | - | 简历文件存储 |

### AI 服务（Python）
| 技术 | 用途 |
|------|------|
| FastAPI + Uvicorn | AI 服务 HTTP 框架（SSE 流式） |
| LangGraph 1.1.10 | 面试官 Agent 状态图编排（checkpoint 持久化于 Redis） |
| LangChain-OpenAI | OpenAI 兼容协议接入各家大模型 |
| aiokafka | 异步事件消费（解析 / 报告 / 评分） |
| redis-py | 面试会话 checkpoint / 短期缓存 |
| httpx | 回调 Java 内部接口（HTTP/1.1） |

### 前端
| 技术 | 版本 | 用途 |
|------|------|------|
| Vue 3 | 3.4（Composition API + `<script setup>`） | 前端框架 |
| TypeScript | 5.x | 类型安全 |
| Vite | 5.x | 构建工具（dev proxy 指向网关） |
| Element Plus | 2.x | UI 组件库 |
| Monaco Editor | - | 代码编辑器（刷题 / 面试编程） |
| ECharts | 5.x | 雷达图 / 仪表盘可视化 |
| Pinia / Vue Router / Axios | - | 状态 / 路由 / 请求 |
| SSE | - | 面试对话流式渲染 |

### AI 模型（BYOK，任意 OpenAI 兼容平台）
| 平台 | 说明 |
|------|------|
| deepseek / 百炼 / moonshot / 智谱 / openai / 硅基流动 / custom | 用户自带 Key，可留空 Base URL 用平台预置值；custom 必须填兼容地址 |

### 数据库 & 中间件
| 组件 | 用途 |
|------|------|
| MySQL 8.0 | 业务数据（20 张表） |
| Redis 7 | 缓存 / Token 黑名单 / 限流 / LangGraph checkpoint |
| Elasticsearch 8 + ik | 题目检索 |
| Kafka 3.7（KRaft） | 异步事件解耦 |
| Nacos 2.3 | 服务注册发现 |
| go-judge 1.13 | 判题沙箱（privileged，内存受限） |

---

## 项目结构

```
cs-interview/
├── backend/                              # Maven 多模块（父 POM 统一版本）
│   ├── interview-common/                 # 公共组件 + 共享数据类（DTO/VO/Entity/Feign 契约）
│   │   └── com.csinterview.common.pojo
│   ├── interview-gateway/                # 网关 :8080
│   │   └── filter/                       # JWT 认证（优先）→ Redis 黑名单 → Lua 限流 → 身份头注入
│   ├── interview-user/                   # 用户 :8081
│   │   └── user/                         # 注册登录 / 用户资料 / BYOK Key / 简历(OSS+Kafka)
│   ├── interview-question/               # 题库 :8082
│   │   └── question/                     # 题库 / ES 检索 / 刷题评分 / 错题本 / 知识树 / 组卷
│   ├── interview-interview/              # 面试 :8083
│   │   └── interview/                    # 会话 CRUD / SSE 桥接 / 组卷 / 报告 / 断线重连
│   ├── interview-judge/                  # 判题 :8084
│   │   └── judge/                        # 判题编排 / go-judge 客户端 / Kafka 回传消费
│   ├── interview-plan/                   # 学习 :8085
│   │   └── plan/                         # 掌握度 EMA / 画像 / 仪表盘 / AI 周计划
│   └── pom.xml
│
├── ai-service/                           # Python AI 服务 :8000
│   ├── app/
│   │   ├── interview/                    # LangGraph 面试官图（graph/nodes/state/context/prompts）
│   │   ├── main.py                       # 路由注册（/health /ai/** /internal/**）
│   │   ├── llm.py                        # BYOK 四要素请求级注入（contextvar）
│   │   ├── kafka_io.py                   # aiokafka 消费者（解析/报告/评分/变式题）
│   │   ├── report_generate.py            # P5 面试报告生成
│   │   ├── quiz_evaluate.py              # P6 简答评分
│   │   ├── plan_generate.py              # P8 周计划生成
│   │   ├── resume_parse.py               # P10 简历结构化解析
│   │   └── settings.py                   # 配置（环境变量占位）
│   ├── scripts/gen_code_meta.py          # LeetCode 代码脚手架生成管线（LLM + 沙箱验证）
│   ├── tests/
│   └── requirements.txt
│
├── frontend/                             # Vue 3 + TS 前端
│   └── src/
│       ├── views/                        # Login/Register/QuestionBank/Practice/InterviewList/
│       │                                 # InterviewRoom/Resume/StudyCenter/Dashboard/Profile
│       ├── components/                   # 业务组件
│       ├── stores/                       # Pinia
│       ├── api/                          # Axios 封装
│       └── router/
│
├── docker/                               # 容器化部署
│   ├── docker-compose.yml                # 全家桶编排（13 个服务）
│   ├── mysql/init/                       # 建表 + 题库数据 SQL（首次启动自动执行）
│   ├── es/                               # ES+ik 镜像 / question 索引初始化
│   ├── go-judge/Dockerfile               # 判题沙箱镜像
│   └── .env.example                      # 环境变量模板
│
├── scripts/                              # 数据生成管线
│   ├── gen_knowledge_sql.py              # 知识树 → SQL
│   ├── gen_question_sql.py               # LeetCode 热题 100 → SQL
│   ├── gen_quiz_sql.py                   # 八股题库 → SQL
│   ├── gen_code_meta_sql.py              # 代码脚手架 → SQL
│   └── data/                             # 生成源数据（JSON）
│
├── docs/                                 # 设计文档（计划书/总体设计/数据库/接口契约/Prompt 体系）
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

# 2. 一键构建并启动全家桶（6 中间件 + 6 Java 服务 + ai-service + 前端）
docker compose up -d --build

# 3. 等待全部 healthy（首次构建 20~60 分钟：容器内编译 6 个 Java 服务 + 前端构建）
docker compose ps

# 4. 打开前端 http://localhost:8088
#    注册账号登录，或使用内置验收账号：m2tester / test123456
```

说明：
- MySQL 首次启动自动执行 `docker/mysql/init/` 全量 DDL + 题库数据导入；ES 由 `es-init` 一次性任务自动创建 ik 索引，无需手动执行
- go-judge 以 privileged 运行（沙箱隔离必需），内置 JDK17 / Python3 / Node 三种语言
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

重启 user 服务使配置生效：

```bash
docker compose restart interview-user
```

### 4. 验证
前端「简历管理」页上传 PDF / DOCX（≤10MB）→ 状态变为解析完成、能看到技能标签即成功。

> 安全提示：AccessKey 等同于你的 OSS 账户凭证，只写在本地 `.env`（已被 .gitignore 忽略），切勿提交仓库或分享给他人。

---

## 本地开发模式（不打包镜像）

中间件用 Compose 起，Java / 前端在 IDE 与 dev server 跑，适合改代码调试。

```bash
# 1. 只起中间件
cd docker && docker compose up -d mysql redis es es-init kafka nacos go-judge

# 2. ai-service（:8000）
cd ai-service
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8000
# 环境变量：AI_INTERNAL_TOKEN / KAFKA_ADDR / REDIS_URL / USER_SERVICE_URL / INTERVIEW_SERVICE_URL

# 3. Java 服务（IDE 或命令行，注册到 Nacos 后由网关 LB 转发）
cd backend
mvn -DskipTests package
# 各服务按 application.yml 默认端口启动；环境相关项为裸占位符，
# 本机开发在 src/main/resources/application-dev.yml 供值（已 gitignore，需自行创建）：
#   MYSQL_URL / MYSQL_USERNAME / MYSQL_PASSWORD / NACOS_ADDR / KAFKA_ADDR
#   REDIS_HOST / REDIS_PORT / REDIS_PASSWORD / ES_URIS / ES_PASSWORD
#   JWT_SECRET / BYOK_AES_KEY / INTERNAL_TOKEN / GOJUDGE_ADDR(judge) / OSS_*(user，可选)

# 4. 前端 dev server（:5173，/api 代理见 vite.config.ts）
cd frontend
npm install
npm run dev
```

端口速查：网关 **8080**（唯一 API 入口）｜前端 5173(dev) / 8088(compose)｜ai-service 8000｜go-judge 5050。

---

## API 概览

所有请求经网关 `http://localhost:8080` 转发，统一响应体 `{code, message, data}`；服务间内部接口（`/internal/**`）不走网关。

### 认证与用户（user 服务）
| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /api/auth/register | 注册 |
| POST | /api/auth/login | 登录（返回 access/refresh token） |
| POST | /api/auth/refresh | 刷新 token |
| POST | /api/auth/logout | 登出（Token 进 Redis 黑名单） |
| GET/PUT | /api/user/me | 当前用户信息 / 更新资料 |
| GET/POST/PUT/DELETE | /api/keys | BYOK Key 管理（CRUD，脱敏回显） |
| POST | /api/keys/{id}/test | Key 连通性测试 |
| GET | /api/keys/usage | 近 N 天用量统计 |
| POST/GET | /api/resumes | 简历上传（PDF/DOCX ≤10MB）/ 列表 |
| PUT | /api/resumes/{id} | 修正解析结果 |
| PUT | /api/resumes/{id}/activate | 设为生效简历 |

### 题库与刷题（question 服务）
| 方法 | 路径 | 说明 |
|------|------|------|
| GET | /api/questions | 分页列表（type/岗位/难度/知识点/keyword 走 ES） |
| GET | /api/questions/{id} | 详情（算法题含 sample 用例与 starter 代码） |
| GET | /api/questions/random | 组卷（弱项优先 / 简历加权 / 纯随机） |
| GET | /api/kp/tree | 知识点树 |
| POST | /api/quiz/submit/objective | 选择题提交（同步判分） |
| POST | /api/quiz/submit/essay | 简答题提交（异步 AI 评分） |
| GET | /api/quiz/evaluation/{id} | 轮询评分结果 |
| GET | /api/quiz/stats | 刷题统计 |
| GET | /api/wrong-book | 错题本（复习打卡） |

### 判题（judge 服务）
| 方法 | 路径 | 说明 |
|------|------|------|
| POST | /api/judge/submissions | 提交判题（排队即返回 submissionNo） |
| GET | /api/judge/submissions/{submissionNo} | 查询结果（AC/WA/TLE/MLE/CE + 用例详情） |
| GET | /api/judge/submissions | 提交记录分页 |

### 模拟面试（interview 服务）
| 方法 | 路径 | 说明 |
|------|------|------|
| POST/GET | /api/interviews | 创建面试（可开简历模式）/ 历史列表 |
| GET | /api/interviews/{id} | 会话详情（消息回放，用于断线重连） |
| GET | /api/interviews/{id}/stream | **SSE** 对话流（stage/token/message_done/interrupt/judge_update/final） |
| POST | /api/interviews/{id}/messages | 用户发言（AI 回复经 SSE 推送） |
| POST | /api/interviews/{id}/code-submit | 算法环节提交代码（转 judge，AI 点评后继续） |
| POST | /api/interviews/{id}/end | 结束面试（进入收尾 + 报告生成） |
| GET | /api/interviews/{id}/report | 面试报告（轮询） |
| GET | /api/interviews/stats | 面试统计（场次/平均分/雷达历史） |

### 学习中心（plan 服务）
| 方法 | 路径 | 说明 |
|------|------|------|
| GET/PUT | /api/profile | 目标岗位 / deadline / 自评水平 |
| GET | /api/dashboard | 学习仪表盘（掌握度/薄弱点/强项） |
| POST | /api/plans/generate | AI 生成周计划 |
| GET | /api/plans/{id} | 计划详情（plan_item 树） |
| POST | /api/plans/{id}/items/{itemId}/check | 计划项打卡 |

---

## 开源协议

本项目仅供学习和个人使用。

---

## 作者

- **Hazard-lzx** - [GitHub](https://github.com/Hazard-lzx)
