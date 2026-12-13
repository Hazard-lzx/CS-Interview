// 后端契约类型（与后端接口定义一一对应的 TS 类型）

/** Element Plus 标签允许的类型，避免在模板中使用 as any */
export type TagType = 'primary' | 'success' | 'info' | 'warning' | 'danger'

export interface R<T> {
  code: number
  message: string
  data: T
}

export interface LoginVO {
  accessToken: string
  refreshToken: string
}

export interface InterviewCreateVO {
  sessionId: number
  threadId: string
  status: string
}

export interface CreateConfig {
  codingEnabled: boolean
  followupMax: number
}

export interface InterviewCreateDTO {
  positionType: string
  interviewType: string
  difficulty: number
  questionCount: number
  resumeEnabled: boolean
  config: CreateConfig
}

export interface InterviewSessionVO {
  sessionId: number
  positionType: string
  interviewType: string
  difficulty: number
  questionCount: number
  status: number // 0待开始 1进行中 2已结束 3中断可恢复
  currentStage: string | null
  overallScore: number | null
  startedAt: string | null
  endedAt: string | null
  createdAt: string
}

export interface PageResult<T> {
  total: number
  records: T[]
}

export interface InterviewStatsVO {
  totalCount: number
  finishedCount: number
  activeCount: number
  avgScore: number | null
  dimensionAvg: Record<string, number>
  history: {
    sessionId: number
    reportedAt: string | null
    overallScore: number | null
    dimensionScores: Record<string, number>
  }[]
}

export interface MessageVO {
  messageId: number
  role: number // 0 AI 1 用户 2 系统
  stage: string
  content: string
  meta: string | null
  createdAt: string
}

export interface InterviewDetailVO {
  sessionId: number
  threadId: string
  positionType: string
  interviewType: string
  difficulty: number
  questionCount: number
  status: number
  currentStage: string | null
  reportStatus: number | null
  startedAt: string | null
  endedAt: string | null
  createdAt: string
  messages: MessageVO[]
}

/** SSE interrupt 事件载荷（算法题） */
export interface CodingInterrupt {
  reason: 'coding'
  questionId: number | null
  title: string
  timeLimitMs: number
  memLimitKb: number
  languages: string[]
}

/** 面试 SSE stage 事件 */
export interface StageEvent {
  stage: string
  index?: number
  total?: number
}

/** 面试 SSE token 增量 */
export interface TokenEvent {
  content?: string
}

/** AI 消息完成事件；messageId 由 Java 落库后回填 */
export interface MessageDoneEvent {
  messageId?: number
  tokenIn?: number
  tokenOut?: number
}

/** 面试最终阶段事件 */
export interface InterviewFinalEvent {
  reportStatus?: number
}

/** SSE 终态/瞬时错误 */
export interface SseErrorEvent {
  code?: number
  message?: string
  terminal?: boolean
}

/** SSE judge_update 事件载荷（判题进度/结果） */
export interface JudgeFailedCase {
  caseIndex: number
  isSample: boolean
  input?: string
  expected?: string
  actual?: string
}

export interface JudgeUpdate {
  submissionNo: string
  status: 'PENDING' | 'JUDGING' | 'FINISHED' | 'FAILED'
  result?: string // AC/WA/TLE/MLE/CE/RE/SE
  passedCases?: number
  totalCases?: number
  maxTimeMs?: number
  maxMemoryKb?: number
  message?: string
  compileError?: string | null
  runtimeError?: string | null
  failedCase?: JudgeFailedCase | null
}

export interface InterviewReportVO {
  sessionId: number
  status: number // 0生成中 1完成 2失败
  overallScore: number | null
  dimensionScores: Record<string, number> | null
  summary: string | null
  strengths: string[] | null
  weaknesses: { kp: string; desc: string }[] | null
  suggestions: string[] | null
  questionReviews: {
    title: string
    score: number
    oneLineComment: string
    weight?: number
    contributionPct?: number
    dimensions?: Record<string, number>
    weaknessTags?: string[]
    attemptCount?: number
    nonAnswer?: boolean
    degraded?: boolean
  }[] | null
  scoreBreakdown?: ScoreBreakdown | null
  createdAt: string | null
}

export interface ScoreBreakdownItem {
  questionId: number | null
  title: string
  type: string
  score: number
  weight: number
  weightedPoints: number
  contributionPct: number
  dimensions: Record<string, number>
  weaknessTags: string[]
  attemptCount: number
  nonAnswer: boolean
  degraded: boolean
  skipped: boolean
  rubricVersion?: string | null
}

export interface ScoreBreakdown {
  method: string
  formula: string
  weights: Record<string, number>
  questionCount: number
  attemptCount: number
  weightedMean10: number
  overallScore: number
  dimensionScores: Record<string, number>
  quality: {
    nonAnswerQuestions: number
    degradedQuestions: number
    skippedQuestions: number
    rubricVersions: string[]
    modelNames: string[]
  }
  items: ScoreBreakdownItem[]
}

// ---------- 学习中心 ----------

export interface UserProfileVO {
  id?: number
  userId?: number
  targetPosition: string
  examDeadline: string | null
  selfLevel: number
  updatedAt?: string
}

export interface KpPoint {
  kpId: number
  kpName: string
  mastery: number // 0-1
  sampleCount: number
}

export interface DashboardVO {
  quizDays: number
  totalQuestions: number
  overallCorrectRate: number | null
  interviewCount: number
  avgInterviewScore: number | null
  weakPoints: KpPoint[]
  strongPoints: KpPoint[]
}

export interface PlanItemVO {
  id: number
  weekNo: number
  dayNo: number | null
  content: string
  kpIds: number[]
  resourceType: string // quiz / interview / review
  resourceId: number | null
  status: number // 0待办 1完成
  completedAt: string | null
}

export interface StudyPlanVO {
  id: number
  title: string
  targetPosition: string
  deadline: string | null
  status: number // 1进行中 2已完成 0已废弃
  createdAt: string
  doneItems: number
  totalItems: number
  items: PlanItemVO[] | null
}

// ---------- 刷题 / 判题 / 个人中心 ----------

export interface QuestionListVO {
  id: number
  type: number // 1选择题 2简答 3算法
  title: string
  difficulty: number // 1简单 2中等 3困难
  positionType: string
  status: number
  kpNames: string[] | null
  kpIds: number[] | null
}

export interface KnowledgePointTreeNode {
  id: number
  name: string
  description: string | null
  sortOrder: number | null
  children: KnowledgePointTreeNode[]
}

export interface QuestionDetailVO {
  id: number
  type: number
  title: string
  content: string | null
  difficulty: number
  positionType: string
  language: string | null
  timeLimitMs: number | null
  memoryLimitKb: number | null
  kpNames: string[] | null
  kpIds: number[] | null
  options: { optionKey: string; content: string }[] | null
  sampleCases: { input: string; expectedOutput: string }[] | null
  codeMetas: Record<string, { preludeCode: string; driverCode: string; starterCode: string }> | null
}

export interface ObjectiveSubmitVO {
  recordId: number
  isCorrect: boolean
  correctOptionKey: string
  analysis: string | null
}

export interface QuizEvaluationVO {
  evaluationId: number
  status: 'PENDING' | 'DONE' | 'FAILED'
  score: number | null
  verdict: string | null // correct / partial / wrong
  keyPointsHit: string[] | null
  keyPointsMissed: string[] | null
  suggestion: string | null
  errorTags: string[] | null
  error: string | null
}

export interface QuizRecordVO {
  id: number
  /** 简答 AI 评分 ID，用于回看评分详情；非简答题为 null */
  evaluationId: number | null
  questionId: number
  questionTitle: string
  type: number
  answerContent: string | null
  isCorrect: boolean | null
  score: number | null
  durationMs: number | null
  createdAt: string
}

export interface QuizStatsVO {
  totalDays: number
  totalQuestions: number
  correctRate: number | null
  daily: { date: string; count: number; correctCount: number; correctRate: number | null }[]
  kpHeat: { kpId: number; kpName: string; count: number; correctCount: number; correctRate: number | null }[]
}

export interface WrongBookVO {
  id: number
  questionId: number
  questionTitle: string
  type: number
  difficulty: number
  kpIds: number[] | null
  kpNames: string[] | null
  wrongCount: number
  errorTags: string[] | null
  status: number // 1待消灭 0已掌握
  lastWrongAt: string | null
  createdAt: string
}

export interface JudgeResultVO {
  submissionNo: string
  status: 'PENDING' | 'JUDGING' | 'FINISHED' | 'FAILED'
  result?: string // AC/WA/TLE/MLE/CE/RE/SE
  passedCases?: number
  totalCases?: number
  maxTimeMs?: number
  maxMemoryKb?: number
  compileError?: string
  runtimeError?: string
  failedCase?: JudgeFailedCase
}

export interface UserVO {
  id: number
  username: string
  nickname: string | null
  email: string | null
  avatar: string | null
  role: number // 0学生 1管理员
  createdAt: string
}

export interface ApiKeyVO {
  id: number
  provider: string
  label: string | null
  maskedKey: string
  baseUrl: string | null
  modelName: string | null
  isDefault: boolean
  status: number // 1可用 0失效
  lastTestAt: string | null
  lastTestOk: number | null // 1成功 0失败
  createdAt: string
}

export interface LlmModelVO {
  id: string
  name: string
  recommended?: boolean
  inputPricePerM?: number
  outputPricePerM?: number
  tag?: string
  aliases?: string[]
}

export interface LlmProviderVO {
  id: string
  name: string
  baseUrl: string
  docUrl?: string
  keyHint?: string
  keyPrefix?: string
  models: LlmModelVO[]
}

export interface LlmCatalogVO {
  version: number
  updated?: string
  note?: string
  providers: LlmProviderVO[]
}

export interface KeyTestResultVO {
  ok: boolean
  latencyMs: number | null
  error: string | null
  tokenIn: number | null
  tokenOut: number | null
}

export interface KeyUsageVO {
  daily: { statDate: string; callCount: number; tokenIn: number; tokenOut: number }[]
  byKey: { keyId: number; provider: string; label: string | null; callCount: number; tokenIn: number; tokenOut: number }[]
}

// ---------- 简历驱动 ----------

/** P10 结构化解析结果（resume.parsedContent 的 JSON 形态） */
export interface ResumeParsedContent {
  skills: { name: string; level: string }[]
  projects: { name: string; role: string; stack: string[]; highlights: string[] }[]
  education: { school: string; major: string; degree: string }
}

export interface ResumeVO {
  resumeId: number
  fileName: string
  /** 原始文件 OSS 地址 */
  fileUrl: string | null
  parseStatus: number // 0待解析 1完成 2失败
  isActive: number // 1当前生效
  errorMsg: string | null
  parsedContent: string | null // 详情返回（JSON 字符串）
  createdAt: string
}
