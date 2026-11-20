import type {
  ApiKeyVO,
  DashboardVO,
  InterviewCreateDTO,
  InterviewCreateVO,
  InterviewDetailVO,
  InterviewReportVO,
  InterviewSessionVO,
  JudgeResultVO,
  KeyTestResultVO,
  KeyUsageVO,
  LoginVO,
  ObjectiveSubmitVO,
  PageResult,
  PlanItemVO,
  QuestionDetailVO,
  QuestionListVO,
  QuizEvaluationVO,
  QuizRecordVO,
  QuizStatsVO,
  ResumeVO,
  StudyPlanVO,
  UserVO,
  UserProfileVO,
  WrongBookVO,
} from '@/types'
import { del, get, post, put, upload } from './http'

export const authApi = {
  login: (username: string, password: string) =>
    post<LoginVO>('/api/auth/login', { username, password }),
  register: (dto: { username: string; password: string; nickname?: string }) =>
    post<number>('/api/auth/register', dto),
}

export const userApi = {
  me: () => get<UserVO>('/api/user/me'),
  updateMe: (dto: { nickname?: string; email?: string; avatar?: string }) =>
    put<UserVO>('/api/user/me', dto),
}

export const keyApi = {
  list: () => get<ApiKeyVO[]>('/api/keys'),
  create: (dto: {
    provider: string
    label?: string
    apiKey: string
    baseUrl?: string
    modelName?: string
    isDefault?: boolean
  }) => post<ApiKeyVO>('/api/keys', dto),
  update: (
    id: number,
    dto: { label?: string; apiKey?: string; baseUrl?: string; modelName?: string; isDefault?: boolean },
  ) => put<ApiKeyVO>(`/api/keys/${id}`, dto),
  remove: (id: number) => del<void>(`/api/keys/${id}`),
  test: (id: number) => post<KeyTestResultVO>(`/api/keys/${id}/test`),
  usage: (days = 30) => get<KeyUsageVO>('/api/keys/usage', { days }),
}

export const profileApi = {
  get: () => get<UserProfileVO | null>('/api/profile'),
  update: (dto: { targetPosition: string; examDeadline?: string | null; selfLevel?: number }) =>
    put<UserProfileVO>('/api/profile', dto),
}

export const dashboardApi = {
  get: () => get<DashboardVO>('/api/dashboard'),
}

export const planApi = {
  generate: (weeks: number) => post<void>(`/api/plans/generate?weeks=${weeks}`),
  list: () => get<StudyPlanVO[]>('/api/plans'),
  detail: (id: number) => get<StudyPlanVO>(`/api/plans/${id}`),
  check: (planId: number, itemId: number) =>
    post<PlanItemVO>(`/api/plans/${planId}/items/${itemId}/check`),
}

export const questionApi = {
  search: (params: {
    pageNum?: number
    pageSize?: number
    type?: number
    difficulty?: number
    positionType?: string
    kpId?: number
    keyword?: string
  }) => get<PageResult<QuestionListVO>>('/api/questions/search', params),
  detail: (id: number) => get<QuestionDetailVO>(`/api/questions/${id}`),
}

export const quizApi = {
  submitObjective: (dto: { questionId: number; optionKey: string; durationMs: number }) =>
    post<ObjectiveSubmitVO>('/api/quiz/submit/objective', dto),
  submitEssay: (dto: { questionId: number; answer: string; durationMs: number }) =>
    post<QuizEvaluationVO>('/api/quiz/submit/essay', dto),
  evaluation: (id: number) => get<QuizEvaluationVO>(`/api/quiz/evaluation/${id}`),
  records: (params: { pageNum?: number; pageSize?: number; type?: number }) =>
    get<PageResult<QuizRecordVO>>('/api/quiz/records', params),
  stats: (days = 30) => get<QuizStatsVO>('/api/quiz/stats', { days }),
}

export const judgeApi = {
  submit: (dto: { questionId: number; language: string; code: string }) =>
    post<JudgeResultVO>('/api/judge/submissions', dto),
  get: (submissionNo: string) => get<JudgeResultVO>(`/api/judge/submissions/${submissionNo}`),
}

export const wrongBookApi = {
  page: (params: { pageNum?: number; pageSize?: number; status?: number; errorTag?: string }) =>
    get<PageResult<WrongBookVO>>('/api/wrong-book', params),
  review: (id: number, result: boolean) => post<void>(`/api/wrong-book/${id}/review`, { result }),
}

export const interviewApi = {
  create: (dto: InterviewCreateDTO) => post<InterviewCreateVO>('/api/interviews', dto),
  page: (params: { pageNum?: number; pageSize?: number; status?: number }) =>
    get<PageResult<InterviewSessionVO>>('/api/interviews', params),
  detail: (id: number) => get<InterviewDetailVO>(`/api/interviews/${id}`),
  sendMessage: (id: number, content: string) =>
    post<void>(`/api/interviews/${id}/messages`, { content }),
  codeSubmit: (
    id: number,
    body: { action: string; questionId?: number; code?: string; language: string },
  ) => post<void>(`/api/interviews/${id}/code-submit`, body),
  end: (id: number) => post<void>(`/api/interviews/${id}/end`),
  report: (id: number) => get<InterviewReportVO | null>(`/api/interviews/${id}/report`),
}

/** M11 简历管理 */
export const resumeApi = {
  upload: (file: File) => upload<ResumeVO>('/api/resumes', file),
  list: () => get<ResumeVO[]>('/api/resumes'),
  detail: (id: number) => get<ResumeVO>(`/api/resumes/${id}`),
  update: (id: number, content: string) => put<ResumeVO>(`/api/resumes/${id}`, { content }),
  activate: (id: number) => put<ResumeVO>(`/api/resumes/${id}/activate`),
  remove: (id: number) => del<void>(`/api/resumes/${id}`),
}
