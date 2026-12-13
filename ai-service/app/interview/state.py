"""InterviewState 与评分官结构化 Schema

state 字段会被 checkpoint 持久化到 Redis，因此只放可序列化数据
（dict/list/str/int/bool），严禁放明文 Key 或 LLM 实例。
"""
from typing import Annotated, TypedDict

from langgraph.graph import add_messages
from pydantic import BaseModel, Field


class Critique(BaseModel):
    """八股回答结构化评分（P3）"""

    score: float = Field(ge=0, le=10, description="三维综合 0-10，保留一位小数")
    dimensions: dict[str, float] = Field(default_factory=dict, description="accuracy/depth/clarity 三维 0-10")
    weakness_tags: list[str] = Field(default_factory=list, description="格式 类型:对象，每次最多 3 个")
    need_followup: bool = Field(default=False, description="score<7 且有可追问缺口时 true（路由另有规则兜底）")
    followup_question: str | None = Field(None, description="追问问题，一次只追一层")
    key_points_missed: list[str] = Field(default_factory=list, description="未覆盖的标准要点（进报告）")
    followup_source: str | None = Field(
        default="free",
        description="追问来源：question_bank（题库当前题）/project_highlight（简历项目亮点）/free（自由生成）/none",
    )
    trigger_evidence: str | None = Field(
        default="",
        description="候选人本次回答中触发追问的原话片段（逐字引用），无则空字符串",
    )


class SelfIntroCritique(BaseModel):
    """自我介绍轻量评估（不计分，仅暖场 + 提取深挖点）"""

    strengths_summary: str = Field(default="", description="一句话概括亮点")
    dig_point: str | None = Field(None, description="最值得后续深挖的一个点，无则 None")


class CodingScore(BaseModel):
    """编程题结构化评分（P4 的打分子集；点评正文由提问官流式外发）"""

    score: float = Field(ge=0, le=10, description="coding 维度 0-10，与八股同一标尺")
    weakness_tags: list[str] = Field(default_factory=list)


class InterviewState(TypedDict, total=False):
    """面试图全局状态（运行时补充字段）

    整型/布尔字段由节点显式覆盖（无 reducer）；messages 用 add_messages 追加合并。
    """

    # ---------- 会话元信息 ----------
    messages: Annotated[list, add_messages]  # 对话消息流（AI/用户）
    processed_message_ids: list[str]  # 已恢复的客户端 requestId，用于单实例重启后判断消息是否已处理
    duplicate_message: bool  # wait_user 收到已处理 requestId 时置位，图内 no-op 后重新等待
    resume_context: dict | None  # 简历摘要 {skills, projects}（项目深挖面注入）
    session_id: str
    user_id: str
    thread_id: str  # checkpointer 恢复凭证
    position_type: str  # backend/frontend/...
    interview_type: str  # technical/bagu/project/hr
    difficulty: int

    # ---------- 题目与进度 ----------
    question_queue: list[dict]  # Java 侧预组卷的题目（项目面为虚拟亮点队列）
    current_question: dict | None  # {questionId, title, type, kpId, ...}
    question_index: int  # 当前第几题（从 1 计）
    question_count: int  # 计划总题数（进度条用）
    followup_depth: int  # 当前题已追问次数
    followup_max: int  # 追问上限（默认 2）
    coding_enabled: bool  # 是否含算法手撕环节
    covered_highlights: list[str]  # 项目深挖面已覆盖的简历亮点

    # ---------- 评分官输出 ----------
    critique: dict | None  # 最近一次 Critique 结构化结果（model_dump 后的 dict）
    scores: list[dict]  # 每题评分累积 [{questionId, title, score, dimensions, weaknessTags, ...}]

    # ---------- 算法题 ----------
    coding_question: dict | None  # 当前算法题（含 content/sampleCases/limits）
    judge_result: dict | None  # 判题回填 {result, passedCases, ...}（judge 服务产出）

    # ---------- 阶段控制 ----------
    stage: str  # open/self_intro/bagu/followup/coding/closing
    finished: bool
    ended_at: str | None  # 面试完成时间；final 事件在状态提交后发出

    # ---------- 运行时补充字段 ----------
    end_requested: bool  # 用户主动结束（/end）——等待节点收到后置位，条件边跳收尾
    coding_done: bool  # 算法环节已处理（提交/跳过均置位）
    closing_question: str | None  # 收尾反问环节候选人提出的问题
    dig_point: str | None  # 自我介绍提取的深挖点（给首题过渡用）
