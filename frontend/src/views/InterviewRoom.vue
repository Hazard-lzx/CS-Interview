<script setup lang="ts">
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { interviewApi, judgeApi, questionApi } from '@/api'
import { isAuthRedirecting } from '@/api/http'
import { connectSse, type SseConnection } from '@/sse'
import type { CodingInterrupt, InterviewDetailVO, InterviewReportVO, JudgeResultVO, JudgeUpdate, MessageVO } from '@/types'
import { loadMonaco } from '@/utils/monacoLoader'
import { clearCodeDrafts, loadCodeDrafts, persistCodeDrafts } from '@/utils/codeDraft'

/** 报告弹窗按需加载：不点报告不下载 ECharts */
const ReportDialog = defineAsyncComponent(() => import('@/components/ReportDialog.vue'))

const props = defineProps<{ id: string }>()
const sessionId = Number(props.id)
const router = useRouter()

/* ---------------- 常量映射 ---------------- */
const STAGES = ['open', 'self_intro', 'bagu', 'followup', 'coding', 'closing'] as const
const STAGE_LABEL: Record<string, string> = {
  open: '开场',
  self_intro: '自我介绍',
  bagu: '八股问答',
  followup: '追问',
  coding: '算法手撕',
  closing: '收尾',
}

/* ---------------- 状态 ---------------- */
const detail = ref<InterviewDetailVO | null>(null)
const messages = ref<MessageVO[]>([])
/** 正在流式输出的 AI 文本（message_done 后固化成气泡） */
const streamingText = ref('')
/** AI 正在生成回复（输入框禁用） */
const aiBusy = ref(false)
const finished = ref(false)
const stage = ref({ name: 'open', index: 0, total: 0 })
const errorTip = ref('')
const loadError = ref('')
const loadingDetail = ref(true)

const inputText = ref('')
const sending = ref(false)
/** 同一次用户发言断线重试复用 requestId；成功应答后清空 */
let pendingSend: { requestId: string; content: string } | null = null

/** 算法题中断态（interrupt 事件） */
const coding = ref<CodingInterrupt | null>(null)
/** 代码面板是否收起（保留编辑器实例，展开后可继续查看/作答） */
const codingCollapsed = ref(false)
const code = ref('')
const language = ref('java')
/** 各语言草稿（内存态，切换语言不丢代码） */
const drafts = ref<Record<string, string>>({})
/** 已保存到本地的草稿基线，内容与之一致时不提示未保存 */
const savedDrafts = ref<Record<string, string>>({})
/** 切换前的语言，用于取消切换时回滚 */
const prevLanguage = ref('java')
/** 当前算法题各语言的 LeetCode 风格起始代码 */
const starterMap = ref<Record<string, string>>({})
const submittingCode = ref(false)
/** 当前算法题是否已提交（面试判题为一次性流程，提交后保留面板但只读） */
const codingSubmitted = ref(false)
/** 判题进度（judge_update 事件）：PENDING 判题中 → FINISHED 出结果 */
const judgeUpdate = ref<JudgeUpdate | null>(null)

/** 自测运行：走练习判题接口，不占用面试的一次性提交 */
const selfTesting = ref(false)
const selfTestResult = ref<JudgeResultVO | null>(null)
let selfTestTimer: ReturnType<typeof setTimeout> | null = null
let selfTestSeq = 0

/** 报告 */
const reportVisible = ref(false)
const report = ref<InterviewReportVO | null>(null)
/** 报告获取失败/超时提示 */
const reportError = ref('')
let reportTimer: ReturnType<typeof setInterval> | null = null
/** 独立看门狗：请求挂起时也能按时结束“生成中” */
let reportDeadlineTimer: ReturnType<typeof setTimeout> | null = null
let reportPolling = false
let reportFailures = 0
let reportNullCount = 0
/** 轮询代次：关闭/超时/重试后丢弃过期响应 */
let reportEpoch = 0
/** 轮询间隔 3s；最长等待 90s；连续失败 3 次或连续为空 3 次即停止 */
const REPORT_POLL_INTERVAL = 3000
const REPORT_POLL_TIMEOUT = 90_000
const REPORT_MAX_FAILURES = 3
const REPORT_MAX_NULL = 3

let sse: SseConnection | null = null
let reconnectTimer: ReturnType<typeof setTimeout> | null = null
let reconnectAttempt = 0
let sseSeq = 0
let disposed = false
/** SSE 是否已建立（断线时输入禁用并显示重新连接） */
const sseConnected = ref(false)
const sseConnecting = ref(false)
/** 终态错误（如未配置 Key）：停止退避重连，引导去模型配置 */
const sseTerminal = ref(false)
/** SSE 错误已提示过（重连期间去重，恢复后重置） */
const sseErrorShown = ref(false)
const listEl = ref<HTMLDivElement>()

/* ---------------- Monaco（interrupt 到达时挂载） ---------------- */
const editorEl = ref<HTMLDivElement>()
let editor: import('monaco-editor').editor.IStandaloneCodeEditor | null = null
/** Monaco 按需加载后的模块引用（未进入手撕环节不加载） */
let monacoApi: typeof import('monaco-editor') | null = null
const LANG_MAP: Record<string, string> = { java: 'java', python3: 'python', javascript: 'javascript' }
const LANG_LABEL: Record<string, string> = { java: 'Java', python3: 'Python 3', javascript: 'JavaScript' }

function langToMonaco(lang: string): string {
  return LANG_MAP[lang] || 'java'
}

function editorLang(): string {
  return langToMonaco(language.value)
}

function starterFor(lang: string): string {
  return starterMap.value[lang] || ''
}

/** 本地草稿作用域：按面试场次 + 题目隔离 */
function draftScope(questionId: number): string {
  return `interview:${sessionId}:${questionId}`
}

/** 起始代码迟到的场景：仅当编辑器仍为空白时才填充，避免覆盖用户已写内容 */
function applyStarterIfPristine() {
  if (!editor) return
  if (editor.getValue().trim()) return
  const starter = starterFor(language.value)
  editor.setValue(starter)
  code.value = starter
  drafts.value[language.value] = starter
}

/** 拉取题目元数据里的起始代码；失败时保留空编辑器，不影响作答 */
async function loadStarter(questionId: number | null) {
  starterMap.value = {}
  if (questionId == null) {
    if (editor) {
      editor.setValue('')
      code.value = ''
    }
    return
  }
  try {
    const q = await questionApi.detail(questionId)
    if (coding.value?.questionId !== questionId) return
    starterMap.value = Object.fromEntries(
      Object.entries(q.codeMetas || {}).map(([lang, meta]) => [lang, meta.starterCode || '']),
    )
  } catch {
    if (coding.value?.questionId !== questionId) return
  }
  applyStarterIfPristine()
}

watch(coding, async (val) => {
  codingCollapsed.value = false
  if (!val) {
    // 结束/跳过/新阶段后卸载编辑器，下一次手撕重新挂载
    stopSelfTest()
    selfTestResult.value = null
    editor?.dispose()
    editor = null
    codingSubmitted.value = false
    return
  }
  stopSelfTest()
  selfTestResult.value = null
  codingSubmitted.value = false
  drafts.value = {}
  savedDrafts.value = {}
  code.value = ''
  prevLanguage.value = language.value
  const saved = val.questionId != null ? loadCodeDrafts(draftScope(val.questionId)) : {}
  drafts.value = { ...saved }
  savedDrafts.value = { ...saved }
  // 只有真正进入算法手撕才加载 Monaco；等待期间若已离开该题则放弃挂载
  const monaco = await loadMonaco()
  if (coding.value !== val) return
  monacoApi = monaco
  await nextTick()
  if (coding.value !== val) return
  if (!editorEl.value) return
  if (!editor) {
    editor = monaco.editor.create(editorEl.value, {
      value: '',
      language: editorLang(),
      minimap: { enabled: false },
      automaticLayout: true,
      fontSize: 13,
      scrollBeyondLastLine: false,
      theme: 'vs',
    })
    editor.onDidChangeModelContent(() => {
      code.value = editor!.getValue()
      // 代码一变，旧的自测结果就过期了
      selfTestResult.value = null
      if (selfTesting.value) stopSelfTest()
    })
  }
  editor.updateOptions({ readOnly: false })
  const initial = drafts.value[language.value] !== undefined
    ? drafts.value[language.value]
    : starterFor(language.value)
  editor.setValue(initial)
  code.value = initial
  drafts.value[language.value] = initial
  monaco.editor.setModelLanguage(editor.getModel()!, editorLang())
})

/** 当前编辑器内容是否相对初始代码有改动（已保存的代码不算） */
const hasDirtyCode = computed(() => {
  if (!coding.value || codingSubmitted.value || !editor) return false
  // 读取 code.value 建立响应式依赖；编辑器变更时该 ref 会同步更新
  const val = code.value
  return (
    val.trim() !== '' &&
    val !== starterFor(language.value) &&
    val !== savedDrafts.value[language.value]
  )
})

/** 切换语言：先保存当前语言草稿，再恢复目标语言草稿（无草稿用初始代码） */
async function onLangChange(next: string) {
  const prev = prevLanguage.value
  if (codingSubmitted.value || next === prev) return
  const current = editor?.getValue() ?? code.value
  drafts.value[prev] = current
  if (!editor?.getModel()) {
    prevLanguage.value = next
    return
  }
  monacoApi?.editor.setModelLanguage(editor.getModel()!, langToMonaco(next))
  const nextValue = drafts.value[next] !== undefined ? drafts.value[next] : starterFor(next)
  editor.setValue(nextValue)
  code.value = nextValue
  drafts.value[next] = nextValue
  prevLanguage.value = next
}

/** 保存当前语言代码到本地草稿 */
function saveCode() {
  const qid = coding.value?.questionId
  if (!editor || !qid || codingSubmitted.value) return
  drafts.value[language.value] = editor.getValue()
  persistCodeDrafts(draftScope(qid), drafts.value)
  savedDrafts.value = { ...drafts.value }
  ElMessage.success('代码已保存')
}

/** 重置为当前语言的初始代码 */
async function resetCode() {
  const qid = coding.value?.questionId
  if (!editor || codingSubmitted.value) return
  try {
    await ElMessageBox.confirm('确定重置为当前语言的初始代码？当前修改将丢失。', '重置代码', {
      type: 'warning',
      confirmButtonText: '重置',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  const starter = starterFor(language.value)
  editor.setValue(starter)
  code.value = starter
  drafts.value[language.value] = starter
  if (qid) {
    persistCodeDrafts(draftScope(qid), drafts.value)
    savedDrafts.value = { ...drafts.value }
  }
  ElMessage.success('已重置为初始代码')
}

function onBeforeUnload(e: BeforeUnloadEvent) {
  if (!hasDirtyCode.value) return
  e.preventDefault()
  e.returnValue = ''
}

onBeforeRouteLeave(async () => {
  // 登录失效的强制跳转直接放行，避免用户被困在当前页
  if (isAuthRedirecting()) return true
  if (!hasDirtyCode.value) return true
  try {
    await ElMessageBox.confirm('当前代码尚未保存，离开后未保存的修改将丢失。确定离开？', '离开页面', {
      type: 'warning',
      confirmButtonText: '离开',
      cancelButtonText: '留下',
    })
    return true
  } catch {
    return false
  }
})

function goInterviewList() {
  const back = window.history.state?.back
  // 从带页码的面试列表进来的，走历史返回以保留分页
  if (typeof back === 'string' && (back === '/interviews' || back.startsWith('/interviews?'))) {
    router.back()
  } else {
    router.push('/interviews')
  }
}

/* ---------------- SSE ---------------- */
function handleStageEvent(data: any) {
  // 重连成功（服务端回放 stage），清除错误提示
  if (sseErrorShown.value) {
    sseErrorShown.value = false
    errorTip.value = ''
  }
  const prevStage = stage.value.name
  if (data?.stage) stage.value = { name: data.stage, index: data.index ?? 0, total: data.total ?? 0 }
  // 代码已提交且 AI 从 coding 进入下一阶段：自动收起侧栏，把空间还给对话
  if (
    coding.value &&
    codingSubmitted.value &&
    data?.stage &&
    data.stage !== 'coding' &&
    prevStage === 'coding'
  ) {
    codingCollapsed.value = true
  }
}

/** 展开代码面板并重新布局 Monaco（收起期间容器尺寸为 0） */
function expandCoding() {
  codingCollapsed.value = false
  nextTick(() => editor?.layout())
}

function handleMessageDone(data?: { messageId?: number }) {
  const serverId = Number(data?.messageId) || null
  const content = streamingText.value
  if (content) {
    streamingText.value = ''
    aiBusy.value = false
    // 重连后的消息同步可能已先拉到这条消息：按服务端 messageId 去重
    if (!serverId || !messages.value.some((m) => m.messageId === serverId)) {
      messages.value.push({
        messageId: serverId ?? Date.now(),
        role: 0,
        stage: stage.value.name,
        content,
        meta: null,
        createdAt: new Date().toISOString(),
      })
    }
    scrollBottom()
    return
  }
  aiBusy.value = false
  // 重连占位：本地没有流式内容，按服务端 messageId 判断是否需要补齐完整消息
  if (serverId && !messages.value.some((m) => m.messageId === serverId)) {
    void syncMessages()
  }
  scrollBottom()
}

function handleFinal() {
  finished.value = true
  aiBusy.value = false
  coding.value = null
  codingSubmitted.value = false
  freezeElapsedTimer()
  openReport()
}

function handleSseError(data: any) {
  sseConnected.value = false
  sseConnecting.value = false
  const firstTerminal = !!data?.terminal && !sseTerminal.value
  if (data?.terminal) {
    sseTerminal.value = true
    if (reconnectTimer) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }
  // 终态错误必须展示真实原因；普通错误重连期间只提示一次
  if (!sseErrorShown.value || firstTerminal) {
    sseErrorShown.value = true
    errorTip.value = data?.message || 'AI 服务暂时不可用'
    ElMessage.error(errorTip.value)
  }
  aiBusy.value = false
}

function handleSseOpen(resync: boolean) {
  sseConnected.value = true
  sseConnecting.value = false
  sseTerminal.value = false
  reconnectAttempt = 0
  if (sseErrorShown.value) {
    sseErrorShown.value = false
    errorTip.value = ''
  }
  if (resync) {
    // 断线期间 AI 仍会继续生成并落库：丢弃本地半截流，重新拉取完整消息历史
    streamingText.value = ''
    void syncMessages()
  }
}

function goAiConfig() {
  router.push('/profile')
}

/** 指数退避重连：1s/2s/4s/8s/15s 上限，覆盖算法手撕等所有未结束状态 */
function scheduleReconnect() {
  if (disposed || finished.value || sseTerminal.value || reconnectTimer) return
  const delay = Math.min(15000, 1000 * 2 ** Math.min(reconnectAttempt, 4))
  reconnectAttempt += 1
  reconnectTimer = setTimeout(() => {
    reconnectTimer = null
    if (!finished.value) connectStream(true)
  }, delay)
}

/** 手动重新连接 */
function reconnectNow() {
  if (finished.value) return
  if (reconnectTimer) {
    clearTimeout(reconnectTimer)
    reconnectTimer = null
  }
  reconnectAttempt = 0
  ElMessage.info('正在重新连接…')
  connectStream(true)
}

function connectStream(resync = false) {
  const seq = ++sseSeq
  if (reconnectTimer) {
    clearTimeout(reconnectTimer)
    reconnectTimer = null
  }
  sse?.abort()
  sseConnected.value = false
  sseConnecting.value = true
  sse = connectSse(`/api/interviews/${sessionId}/stream`, {
    open: () => {
      if (seq === sseSeq) handleSseOpen(resync)
    },
    stage: handleStageEvent,
    token: (d: any) => {
      aiBusy.value = true
      streamingText.value += d?.content ?? ''
      scrollBottom()
    },
    message_done: handleMessageDone,
    interrupt: (d: CodingInterrupt) => {
      // 断线重连时服务端会回放当前 interrupt，避免重置用户正在写的草稿
      if (coding.value?.questionId === d.questionId) return
      codingSubmitted.value = false
      coding.value = d
      judgeUpdate.value = null
      language.value = d.languages?.includes('java') ? 'java' : d.languages?.[0] || 'java'
      void loadStarter(d.questionId)
      ElMessage.info('进入算法手撕环节，完成编码后点击「提交运行」')
    },
    judge_update: (d: JudgeUpdate) => {
      mergeJudgeUpdate(d)
      if (d.status === 'FINISHED' || d.status === 'FAILED') {
        const ok = d.result === 'AC'
        ElMessage({
          message: `判题完成：${d.result}（${d.passedCases ?? 0}/${d.totalCases ?? 0} 用例）`,
          type: ok ? 'success' : 'warning',
        })
        void loadJudgeDetail(d.submissionNo)
      }
    },
    final: handleFinal,
    error: handleSseError,
  })
  // 服务端 complete 或网络断开：未结束则按退避自动重连（服务端按 /state 回放）
  sse.done.then(() => {
    if (disposed || seq !== sseSeq) return
    sseConnected.value = false
    sseConnecting.value = false
    if (!finished.value && !sseTerminal.value) scheduleReconnect()
  })
}

/* ---------------- 操作 ---------------- */
const codingActive = computed(() => !!coding.value && !codingSubmitted.value)

/** 作答区基础可输入条件（与连接状态无关） */
const canCompose = computed(
  () =>
    !!detail.value &&
    detail.value.status !== 2 &&
    !codingActive.value &&
    !finished.value,
)
/** 断线时仍允许先打草稿（即使 AI 还在生成），恢复连接后再发送 */
const inputEditable = computed(() => canCompose.value && (!aiBusy.value || !sseConnected.value))
/** 发送条件：可输入且连接正常、AI 空闲 */
const inputEnabled = computed(() => canCompose.value && !aiBusy.value && sseConnected.value)

/** 合并判题进度（SSE 可能只带回部分字段） */
function mergeJudgeUpdate(d: JudgeUpdate) {
  const prev = judgeUpdate.value
  judgeUpdate.value = {
    submissionNo: d.submissionNo || prev?.submissionNo || '',
    status: d.status || prev?.status || 'PENDING',
    message: d.message ?? prev?.message,
    result: d.result ?? prev?.result,
    passedCases: d.passedCases ?? prev?.passedCases,
    totalCases: d.totalCases ?? prev?.totalCases,
    maxTimeMs: d.maxTimeMs ?? prev?.maxTimeMs,
    maxMemoryKb: d.maxMemoryKb ?? prev?.maxMemoryKb,
    compileError: d.compileError ?? prev?.compileError,
    runtimeError: d.runtimeError ?? prev?.runtimeError,
    failedCase: d.failedCase ?? prev?.failedCase,
  }
}

/** 判题结束后补拉一次完整结果（含编译/运行错误） */
async function loadJudgeDetail(submissionNo: string) {
  if (!submissionNo) return
  try {
    const detail = await judgeApi.get(submissionNo)
    if (judgeUpdate.value?.submissionNo !== submissionNo) return
    mergeJudgeUpdate(detail)
  } catch {
    /* 静默：SSE 已带结果 */
  }
}

const inputPlaceholder = computed(() => {
  if (sseConnected.value) return '输入回答，Ctrl + Enter 发送'
  return sseTerminal.value
    ? 'AI Key 不可用，请先到模型配置完成设置'
    : '连接已断开，可先输入草稿，恢复后发送'
})

async function send() {
  const content = inputText.value.trim()
  if (!content) return
  // 断线时保留草稿，只阻止发送
  if (!sseConnected.value) {
    ElMessage.warning('连接已断开，草稿已保留，恢复后可发送')
    return
  }
  const requestId =
    pendingSend?.content === content
      ? pendingSend.requestId
      : globalThis.crypto?.randomUUID?.() || `${Date.now()}-${Math.random().toString(16).slice(2)}`
  pendingSend = { requestId, content }
  inputText.value = ''
  sending.value = true
  try {
    const messageId = await interviewApi.sendMessage(sessionId, requestId, content)
    pendingSend = null
    // 用户消息立即上屏（乐观更新；历史接口为准）
    if (!messages.value.some((m) => m.messageId === messageId)) {
      messages.value.push({
        messageId,
        role: 1,
        stage: stage.value.name,
        content,
        meta: null,
        createdAt: new Date().toISOString(),
      })
    }
    aiBusy.value = true
    scrollBottom(true)
  } catch {
    inputText.value = content
  } finally {
    sending.value = false
  }
}

function stopSelfTest() {
  if (selfTestTimer) {
    clearTimeout(selfTestTimer)
    selfTestTimer = null
  }
  selfTestSeq += 1
  selfTesting.value = false
}

function selfTestTag(result?: string) {
  if (result === 'AC') return 'success'
  if (result === 'CE') return 'info'
  if (result === 'WA' || result === 'TLE' || result === 'MLE') return 'warning'
  return 'danger'
}

/** 自测运行：走练习判题接口，不写入面试消息、不锁定编辑器 */
async function runSelfTest() {
  const qid = coding.value?.questionId
  if (!qid || codingSubmitted.value || selfTesting.value) return
  if (!code.value.trim()) {
    ElMessage.warning('请先编写代码')
    return
  }
  stopSelfTest()
  const seq = selfTestSeq
  selfTesting.value = true
  selfTestResult.value = null
  try {
    const vo = await judgeApi.submit({
      questionId: qid,
      language: language.value,
      code: code.value,
    })
    if (seq !== selfTestSeq || coding.value?.questionId !== qid) return
    if (vo.status === 'FINISHED' || vo.status === 'FAILED') {
      selfTestResult.value = vo
      selfTesting.value = false
      return
    }
    pollSelfTest(vo.submissionNo, 0, qid, seq)
  } catch {
    if (seq === selfTestSeq) selfTesting.value = false
  }
}

function pollSelfTest(submissionNo: string, round: number, qid: number, seq: number) {
  if (seq !== selfTestSeq || coding.value?.questionId !== qid) return
  if (round > 60) {
    selfTesting.value = false
    ElMessage.error('自测超时，请稍后重试')
    return
  }
  selfTestTimer = setTimeout(async () => {
    if (seq !== selfTestSeq || coding.value?.questionId !== qid) return
    try {
      const vo = await judgeApi.get(submissionNo)
      if (seq !== selfTestSeq || coding.value?.questionId !== qid) return
      if (vo.status === 'FINISHED' || vo.status === 'FAILED') {
        selfTestResult.value = vo
        selfTesting.value = false
        return
      }
      pollSelfTest(submissionNo, round + 1, qid, seq)
    } catch {
      if (seq === selfTestSeq) selfTesting.value = false
    }
  }, 1500)
}

async function submitCode(action: 'submit' | 'skip') {
  if (codingSubmitted.value) return
  if (action === 'submit' && !code.value.trim()) {
    ElMessage.warning('请先编写代码')
    return
  }
  if (action === 'submit' && !coding.value?.questionId) {
    ElMessage.error('缺少题目信息，无法提交')
    return
  }
  if (action === 'submit') {
    try {
      await ElMessageBox.confirm(
        '本题代码提交为一次性流程：提交后代码会锁定，无法再修改。建议先点「自测运行」确认编译与用例结果。',
        '确认提交代码？',
        { type: 'warning', confirmButtonText: '确认提交', cancelButtonText: '再改改' },
      )
    } catch {
      return
    }
  }
  const submittedQid = coding.value?.questionId
  submittingCode.value = true
  try {
    await interviewApi.codeSubmit(sessionId, {
      action,
      questionId: submittedQid ?? undefined,
      code: code.value,
      language: language.value,
    })
    messages.value.push({
      messageId: Date.now(),
      role: 1,
      stage: 'coding',
      content:
        action === 'skip'
          ? '（跳过本题）'
          : `（已提交代码 ${language.value}，${code.value.split('\n').length} 行，等待判题…）`,
      meta: null,
      createdAt: new Date().toISOString(),
    })
    if (action === 'submit') {
      // 一次性判题：保留只读面板展示结果，AI 点评由 judge_update 后推流
      stopSelfTest()
      selfTestResult.value = null
      judgeUpdate.value = {
        submissionNo: '',
        status: 'PENDING',
        message: '判题中…',
      }
      codingSubmitted.value = true
      editor?.updateOptions({ readOnly: true })
    } else {
      codingSubmitted.value = true
      coding.value = null
    }
    // 已提交的代码无需保留本地草稿，避免重进同一题恢复旧代码
    if (submittedQid) clearCodeDrafts(draftScope(submittedQid))
    aiBusy.value = true
    scrollBottom(true)
  } catch {
    /* 拦截器已提示 */
  } finally {
    submittingCode.value = false
  }
}

async function endInterview() {
  try {
    await ElMessageBox.confirm('确定提前结束这场面试吗？将跳过剩余题目直接收尾。', '结束面试', {
      confirmButtonText: '结束',
      cancelButtonText: '取消',
      type: 'warning',
    })
  } catch {
    return
  }
  try {
    await interviewApi.end(sessionId)
    aiBusy.value = true
  } catch {
    /* 拦截器已提示 */
  }
}

/* ---------------- 报告轮询 ---------------- */
function stopReportPolling() {
  if (reportTimer) clearInterval(reportTimer)
  reportTimer = null
  if (reportDeadlineTimer) clearTimeout(reportDeadlineTimer)
  reportDeadlineTimer = null
}

async function pollReport() {
  if (reportPolling) return
  const epoch = reportEpoch
  reportPolling = true
  try {
    const vo = await interviewApi.report(sessionId)
    // 弹窗已关闭或已开始新一轮轮询：丢弃过期响应
    if (epoch !== reportEpoch || !reportVisible.value) return
    reportFailures = 0
    if (vo) {
      reportNullCount = 0
      report.value = vo
      if (vo.status !== 0) {
        stopReportPolling()
        return
      }
    } else {
      reportNullCount += 1
      if (reportNullCount >= REPORT_MAX_NULL) {
        reportError.value = '该场次暂无面试报告'
        stopReportPolling()
        return
      }
    }
  } catch {
    if (epoch !== reportEpoch || !reportVisible.value) return
    reportFailures += 1
    if (reportFailures >= REPORT_MAX_FAILURES) {
      reportError.value = '报告加载失败，请稍后重新查看'
      stopReportPolling()
    }
  } finally {
    // 过期请求不清理新一轮的在途标记
    if (epoch === reportEpoch) reportPolling = false
  }
}

function openReport() {
  reportError.value = ''
  reportFailures = 0
  reportNullCount = 0
  reportEpoch += 1
  // 上一轮请求可能仍挂起：先释放占位，避免重试被挡住
  reportPolling = false
  reportVisible.value = true
  stopReportPolling()
  // 独立看门狗：不依赖请求返回，到点必定结束“生成中”
  reportDeadlineTimer = setTimeout(() => {
    if (!reportVisible.value) return
    reportEpoch += 1
    reportPolling = false
    reportError.value = '报告生成超时，请稍后重新查看'
    stopReportPolling()
  }, REPORT_POLL_TIMEOUT)
  pollReport()
  reportTimer = setInterval(pollReport, REPORT_POLL_INTERVAL)
}

/** 弹窗内重试：清掉旧报告，回到“生成中”再重新拉取 */
function retryReport() {
  report.value = null
  openReport()
}

// 关闭弹窗立即停止轮询
watch(reportVisible, (visible) => {
  if (!visible) stopReportPolling()
})

/* ---------------- 辅助 ---------------- */
/** 距底部小于该阈值时才自动跟随新消息，避免用户翻历史时被拽回 */
const NEAR_BOTTOM_PX = 80

function scrollBottom(force = false) {
  const el = listEl.value
  // 用户已向上翻离底部时不再抢占滚动条；首次渲染 el 尚未挂载，交给 nextTick
  if (!force && el && el.scrollHeight - el.scrollTop - el.clientHeight >= NEAR_BOTTOM_PX) return
  nextTick(() => {
    listEl.value?.scrollTo({ top: listEl.value.scrollHeight, behavior: 'smooth' })
  })
}

const stagePercent = computed(() => {
  if (!stage.value.total) return 0
  return Math.min(100, Math.round(((stage.value.index + 0.5) / stage.value.total) * 100))
})

const aiBubbleCount = computed(() => messages.value.filter((m) => m.role === 0).length)

/** 断线重连后从服务端补齐消息：AI 消息仅在 message_done 落库，/state 不重放正文 */
let messageSyncSeq = 0
async function syncMessages() {
  const seq = ++messageSyncSeq
  try {
    const vo = await interviewApi.detail(sessionId)
    if (disposed || seq !== messageSyncSeq) return
    messages.value = vo.messages
    scrollBottom(true)
  } catch {
    /* 拦截器已提示；后续 message_done 仍会触发补齐 */
  }
}

/* ---------------- 面试计时 ---------------- */
/** 计时基准：优先服务端 startedAt；新会话尚未落库时以进入页面时间为准 */
let elapsedStartMs = 0
let elapsedEndMs: number | null = null
let elapsedTimer: ReturnType<typeof setInterval> | null = null
const elapsedSeconds = ref(0)

const elapsedText = computed(() => {
  const total = elapsedSeconds.value
  const h = Math.floor(total / 3600)
  const m = Math.floor((total % 3600) / 60)
  const s = total % 60
  return [h, m, s].map((v) => String(v).padStart(2, '0')).join(':')
})

function updateElapsed() {
  const end = elapsedEndMs ?? Date.now()
  elapsedSeconds.value = Math.max(0, Math.floor((end - elapsedStartMs) / 1000))
}

/** 启动计时：运行中每秒刷新；已结束则按 endedAt 冻结 */
function syncElapsedTimer() {
  if (elapsedTimer) {
    clearInterval(elapsedTimer)
    elapsedTimer = null
  }
  const startedMs = detail.value?.startedAt ? new Date(detail.value.startedAt).getTime() : NaN
  elapsedStartMs = Number.isFinite(startedMs) ? startedMs : Date.now()
  if (finished.value) {
    freezeElapsedTimer()
    return
  }
  elapsedEndMs = null
  updateElapsed()
  elapsedTimer = setInterval(updateElapsed, 1000)
}

/** 结束计时：优先使用服务端 endedAt，否则冻结在当前时刻 */
function freezeElapsedTimer() {
  if (elapsedTimer) {
    clearInterval(elapsedTimer)
    elapsedTimer = null
  }
  // final 事件可能重放，已冻结则不重复刷新
  if (elapsedEndMs != null) {
    updateElapsed()
    return
  }
  const endedMs = detail.value?.endedAt ? new Date(detail.value.endedAt).getTime() : NaN
  elapsedEndMs = Number.isFinite(endedMs) && endedMs > elapsedStartMs ? endedMs : Date.now()
  updateElapsed()
}

/* ---------------- 生命周期 ---------------- */
async function loadDetail() {
  loadingDetail.value = true
  loadError.value = ''
  try {
    const vo = await interviewApi.detail(sessionId)
    detail.value = vo
    messages.value = vo.messages
    // 进入/恢复会话时先定位到最新消息
    scrollBottom(true)
    finished.value = vo.status === 2
    syncElapsedTimer()
    if (vo.currentStage) {
      stage.value = { name: vo.currentStage, index: 0, total: vo.questionCount }
    }
    // 首次进入/刷新：历史消息来自 detail；SSE 只负责增量事件
    // 断线重连时 open 回调会再次补拉消息，避免半截/缺失的 AI 回复
    if (!finished.value) {
      connectStream()
    } else if (vo.reportStatus !== null && vo.reportStatus !== undefined) {
      // 历史场次直接看报告
      openReport()
    }
  } catch (e) {
    loadError.value = e instanceof Error && e.message ? e.message : '面试间加载失败，请稍后重试'
  } finally {
    loadingDetail.value = false
  }
}

onMounted(() => {
  loadDetail()
  window.addEventListener('beforeunload', onBeforeUnload)
})

onBeforeUnmount(() => {
  disposed = true
  window.removeEventListener('beforeunload', onBeforeUnload)
  sse?.abort()
  if (reconnectTimer) clearTimeout(reconnectTimer)
  reconnectTimer = null
  stopSelfTest()
  if (elapsedTimer) clearInterval(elapsedTimer)
  elapsedTimer = null
  editor?.dispose()
  editor = null
  stopReportPolling()
})
</script>

<template>
  <div class="room" v-if="detail">
    <!-- 顶部：面试进度 -->
    <div class="progress-card">
      <div class="progress-head">
        <div class="progress-left">
          <button class="back" @click="goInterviewList" title="返回面试列表">←</button>
          <b class="room-title">面试 #{{ detail.sessionId }}</b>
          <span class="stage-chip">
            <span class="stage-dot" :class="{ live: !finished }" />
            {{ finished ? '已结束' : STAGE_LABEL[stage.name] || stage.name }}
            <template v-if="stage.total && !finished">（{{ stage.index }}/{{ stage.total }}）</template>
          </span>
          <span class="elapsed-chip" data-testid="elapsed-timer" title="面试开始至今用时">
            ⏱ {{ elapsedText }}
          </span>
          <el-button
            v-if="coding && codingCollapsed"
            size="small"
            plain
            class="soft-blue-btn"
            data-testid="expand-coding"
            @click="expandCoding"
            >展开代码</el-button
          >
        </div>
        <div class="progress-track" v-if="stage.total && !finished">
          <div class="progress-fill" :style="{ width: stagePercent + '%' }" />
        </div>
        <el-tag v-if="finished" type="success" size="small" effect="dark" round>已结束</el-tag>
      </div>
      <div class="stage-steps">
        <div
          v-for="(s, i) in STAGES"
          :key="s"
          class="stage-step"
          :class="{ done: STAGES.indexOf(stage.name as any) > i, current: STAGES.indexOf(stage.name as any) === i }"
        >
          <span class="step-dot" />
          <span class="step-name">{{ STAGE_LABEL[s] }}</span>
        </div>
      </div>
    </div>

    <div class="main-area">
      <!-- 对话流 -->
      <div class="chat card">
        <div class="messages" ref="listEl" data-testid="message-list">
          <!-- 判题状态条（提交后 PENDING → FINISHED） -->
          <div v-if="judgeUpdate" class="judge-bar" data-testid="judge-status">
            <template v-if="judgeUpdate.status === 'PENDING' || judgeUpdate.status === 'JUDGING'">
              <span class="judge-spinner" />
              <span>{{ judgeUpdate.message || '沙箱判题中…' }}</span>
            </template>
            <template v-else>
              <el-tag
                size="small"
                effect="dark"
                :type="
                  judgeUpdate.result === 'AC'
                    ? 'success'
                    : judgeUpdate.result === 'SE'
                      ? 'info'
                      : 'danger'
                "
                >{{ judgeUpdate.result }}</el-tag
              >
              <span class="judge-cases">
                用例 {{ judgeUpdate.passedCases ?? 0 }}/{{ judgeUpdate.totalCases ?? 0 }}
              </span>
              <span class="judge-metric" v-if="judgeUpdate.maxTimeMs"
                >{{ judgeUpdate.maxTimeMs }}ms</span
              >
              <span class="judge-metric" v-if="judgeUpdate.maxMemoryKb"
                >{{ Math.round((judgeUpdate.maxMemoryKb ?? 0) / 1024) }}MB</span
              >
            </template>
          </div>
          <div
            v-if="judgeUpdate && (judgeUpdate.compileError || judgeUpdate.runtimeError || (judgeUpdate.result === 'WA' && judgeUpdate.failedCase))"
            class="judge-detail"
          >
            <pre v-if="judgeUpdate.compileError" class="judge-error">编译错误：
{{ judgeUpdate.compileError }}</pre>
            <pre v-else-if="judgeUpdate.runtimeError" class="judge-error">运行错误：
{{ judgeUpdate.runtimeError }}</pre>
            <pre v-else-if="judgeUpdate.failedCase && judgeUpdate.result === 'WA'">失败用例 #{{ judgeUpdate.failedCase.caseIndex }}（{{ judgeUpdate.failedCase.isSample ? '示例' : '隐藏' }}）
输入：{{ judgeUpdate.failedCase.input ?? '(隐藏)' }}
期望：{{ judgeUpdate.failedCase.expected ?? '(隐藏)' }}
实际：{{ judgeUpdate.failedCase.actual ?? '(隐藏)' }}</pre>
          </div>
          <div
            v-for="m in messages"
            :key="m.messageId"
            class="bubble-row"
            :class="m.role === 1 ? 'mine' : 'ai'"
          >
            <div class="avatar" :class="m.role === 1 ? 'me' : 'bot'">
              <template v-if="m.role === 1">我</template>
              <svg v-else viewBox="0 0 24 24" width="16" height="16" fill="none">
                <rect x="4" y="7" width="16" height="12" rx="3" stroke="currentColor" stroke-width="1.8" />
                <circle cx="9.5" cy="13" r="1.4" fill="currentColor" />
                <circle cx="14.5" cy="13" r="1.4" fill="currentColor" />
                <path d="M12 7V4M12 4a2 2 0 0 0-2 2M12 4a2 2 0 0 1 2 2" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </svg>
            </div>
            <div class="bubble">{{ m.content }}</div>
          </div>
          <div v-if="streamingText || aiBusy" class="bubble-row ai">
            <div class="avatar bot">
              <svg viewBox="0 0 24 24" width="16" height="16" fill="none">
                <rect x="4" y="7" width="16" height="12" rx="3" stroke="currentColor" stroke-width="1.8" />
                <circle cx="9.5" cy="13" r="1.4" fill="currentColor" />
                <circle cx="14.5" cy="13" r="1.4" fill="currentColor" />
                <path d="M12 7V4M12 4a2 2 0 0 0-2 2M12 4a2 2 0 0 1 2 2" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
              </svg>
            </div>
            <div class="bubble">
              {{ streamingText }}<span v-if="streamingText" class="caret" /><span
                v-else
                class="typing"
                >思考中…</span
              >
            </div>
          </div>
        </div>

        <div class="input-bar">
          <el-alert v-if="errorTip" :title="errorTip" type="error" :closable="true" class="err" />
          <div class="input-row">
            <el-input
              v-model="inputText"
              type="textarea"
              :autosize="{ minRows: 2, maxRows: 5 }"
              resize="none"
              :placeholder="inputPlaceholder"
              :disabled="!inputEditable"
              @keydown.ctrl.enter.prevent="send"
              data-testid="chat-input"
            />
            <div class="btns">
              <el-button
                v-if="!sseConnected && !finished && sseTerminal"
                type="primary"
                data-testid="go-ai-config"
                @click="goAiConfig"
                >去模型配置</el-button
              >
              <el-button
                v-else-if="!sseConnected && !finished"
                type="warning"
                plain
                :loading="sseConnecting"
                data-testid="reconnect-btn"
                @click="reconnectNow"
                >重新连接</el-button
              >
              <el-button
                type="primary"
                :disabled="!inputEnabled || !inputText.trim()"
                :loading="sending"
                data-testid="send-btn"
                @click="send"
                >发送</el-button
              >
              <el-button
                v-if="!finished"
                type="danger"
                plain
                data-testid="end-btn"
                @click="endInterview"
                >结束面试</el-button
              >
              <el-button v-else type="primary" @click="openReport">查看报告</el-button>
            </div>
          </div>
        </div>
      </div>

      <!-- 算法题侧栏（interrupt 到达时展开；提交后可收起） -->
      <div v-if="coding" v-show="!codingCollapsed" class="coding card" data-testid="coding-panel">
        <div class="coding-head">
          <b class="coding-title">{{ coding.title }}</b>
          <div class="coding-head-right">
            <el-tag size="small" type="warning" effect="plain" round>
              {{ Math.round(coding.timeLimitMs / 1000) }}s / {{ Math.round(coding.memLimitKb / 1024) }}MB
            </el-tag>
            <el-button
              size="small"
              class="soft-blue-btn"
              data-testid="collapse-coding"
              @click="codingCollapsed = true"
              >收起</el-button
            >
          </div>
        </div>
        <div class="coding-lang">
          <span class="lang-label">语言</span>
          <el-select
            v-model="language"
            class="lang-select"
            size="small"
            :disabled="codingSubmitted"
            @change="onLangChange"
          >
            <el-option
              v-for="l in coding.languages"
              :key="l"
              :value="l"
              :label="LANG_LABEL[l] || l"
            />
          </el-select>
          <div class="code-actions">
            <el-button
              size="small"
              class="soft-red-btn"
              type="danger"
              :disabled="codingSubmitted"
              @click="resetCode"
              >重置</el-button
            >
            <el-button
              size="small"
              class="soft-green-btn"
              type="success"
              :disabled="codingSubmitted"
              @click="saveCode"
              >保存</el-button
            >
          </div>
        </div>
        <div class="editor" ref="editorEl"></div>

        <!-- 自测结果：走练习判题接口，不影响本场提交 -->
        <div v-if="selfTestResult" class="self-test" :class="{ ok: selfTestResult.result === 'AC' }">
          <div class="self-test-head">
            <span class="self-test-title">自测结果</span>
            <el-tag size="small" effect="dark" :type="(selfTestTag(selfTestResult.result) as any)">
              {{ selfTestResult.result || selfTestResult.status }}
            </el-tag>
            <span v-if="selfTestResult.passedCases !== undefined" class="self-test-cases">
              通过 {{ selfTestResult.passedCases }}/{{ selfTestResult.totalCases }} 用例
            </span>
            <span class="self-test-note">不影响本题提交</span>
          </div>
          <pre v-if="selfTestResult.compileError" class="judge-error">编译错误：
{{ selfTestResult.compileError }}</pre>
          <pre v-else-if="selfTestResult.runtimeError" class="judge-error">运行错误：
{{ selfTestResult.runtimeError }}</pre>
          <pre
            v-else-if="selfTestResult.failedCase && selfTestResult.result === 'WA'"
            class="judge-error"
            >失败用例 #{{ selfTestResult.failedCase.caseIndex }}（{{ selfTestResult.failedCase.isSample ? '示例' : '隐藏' }}）
输入：{{ selfTestResult.failedCase.input ?? '(隐藏)' }}
期望：{{ selfTestResult.failedCase.expected ?? '(隐藏)' }}
实际：{{ selfTestResult.failedCase.actual ?? '(隐藏)' }}</pre
          >
        </div>

        <div v-if="codingSubmitted" class="coding-lock-tip">
          本题代码已提交，判题与 AI 点评为一次性流程；可查看左侧判题结果，并继续在对话区追问。
        </div>
        <div v-else class="coding-once-hint">
          提交为一次性流程，提交后代码锁定、无法修改；建议先「自测运行」检查编译与用例。
        </div>
        <div class="coding-btns">
          <template v-if="!codingSubmitted">
            <el-button
              :loading="selfTesting"
              :disabled="submittingCode"
              data-testid="self-test-btn"
              @click="runSelfTest"
              >自测运行</el-button
            >
            <el-button :disabled="submittingCode" @click="submitCode('skip')">跳过本题</el-button>
            <el-button
              type="primary"
              :loading="submittingCode"
              data-testid="submit-code-btn"
              @click="submitCode('submit')"
              >提交运行</el-button
            >
          </template>
          <el-button v-else disabled>已提交</el-button>
        </div>
      </div>
    </div>

    <ReportDialog
      v-if="reportVisible"
      v-model="reportVisible"
      :report="report"
      :error="reportError"
      @retry="retryReport"
    />
  </div>
  <div v-else-if="loadError" class="load-error">
    <el-empty :description="loadError">
      <div class="load-error-btns">
        <el-button type="primary" @click="loadDetail">重试</el-button>
        <el-button @click="goInterviewList">返回面试列表</el-button>
      </div>
    </el-empty>
  </div>
  <div v-else class="loading" v-loading="loadingDetail" element-loading-text="加载面试间…"></div>
</template>

<style scoped>
.room {
  max-width: var(--ci-page-max);
  margin: 0 auto;
  padding: 20px 24px 18px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  height: 100vh;
  min-height: 0;
  overflow: hidden;
  box-sizing: border-box;
}
.card {
  box-sizing: border-box;
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 14px 18px;
}

/* ---------- 进度卡 ---------- */
.progress-card {
  flex-shrink: 0;
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 14px 18px;
}
.progress-head {
  display: flex;
  align-items: center;
  gap: 14px;
}
.progress-left {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: 1;
  min-width: 0;
}
.back {
  width: 32px;
  height: 32px;
  border-radius: 9px;
  border: 1px solid var(--ci-border);
  background: var(--ci-surface-2);
  color: var(--ci-text-2);
  font-size: 15px;
  cursor: pointer;
  transition: all 0.2s ease;
}
.back:hover {
  color: var(--ci-text);
  border-color: var(--ci-border-strong);
}
.room-title {
  font-size: 15px;
  color: var(--ci-text);
  white-space: nowrap;
}
.stage-chip {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 4px 12px;
  border-radius: 999px;
  background: var(--ci-primary-soft);
  border: 1px solid rgba(0, 168, 112, 0.28);
  color: var(--ci-primary-strong);
  font-size: 12.5px;
  font-weight: 600;
  white-space: nowrap;
}
.elapsed-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 12px;
  border-radius: 999px;
  background: var(--ci-surface-2);
  border: 1px solid var(--ci-border);
  color: var(--ci-text-2);
  font-size: 12.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.stage-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: var(--ci-text-3);
}
.stage-dot.live {
  background: var(--ci-success);
  box-shadow: 0 0 0 3px rgba(22, 163, 74, 0.18);
  animation: pulse 1.6s ease infinite;
}
@keyframes pulse {
  50% {
    opacity: 0.4;
  }
}
.progress-track {
  flex: 0 1 220px;
  height: 6px;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.12);
  overflow: hidden;
}
.progress-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--ci-gradient);
  box-shadow: 0 1px 6px rgba(0, 168, 112, 0.4);
  transition: width 0.6s cubic-bezier(0.4, 0, 0.2, 1);
}
.stage-steps {
  display: flex;
  justify-content: space-between;
  margin-top: 12px;
  padding: 0 6px;
}
.stage-step {
  display: flex;
  align-items: center;
  gap: 7px;
}
.step-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ci-surface-3);
  border: 1.5px solid var(--ci-border-strong);
  transition: all 0.3s ease;
}
.step-name {
  font-size: 12px;
  color: var(--ci-text-3);
}
.stage-step.done .step-dot {
  background: var(--ci-success);
  border-color: var(--ci-success);
}
.stage-step.done .step-name {
  color: var(--ci-success);
}
.stage-step.current .step-dot {
  background: var(--ci-primary);
  border-color: var(--ci-primary);
  box-shadow: 0 0 0 3px rgba(0, 168, 112, 0.18);
}
.stage-step.current .step-name {
  color: var(--ci-primary-strong);
  font-weight: 600;
}

/* ---------- 主区 ---------- */
.main-area {
  display: flex;
  gap: 14px;
  flex: 1;
  min-height: 0;
  overflow: hidden;
}
.chat {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
}
.messages {
  flex: 1;
  overflow-y: auto;
  padding: 12px 6px;
  min-height: 0;
}
.bubble-row {
  display: flex;
  gap: 12px;
  margin-bottom: 18px;
  align-items: flex-start;
  animation: rise 0.3s ease;
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
}
.bubble-row.mine {
  flex-direction: row-reverse;
}
.avatar {
  flex: 0 0 34px;
  height: 34px;
  border-radius: 11px;
  display: flex;
  align-items: center;
  justify-content: center;
  font-size: 12px;
  font-weight: 600;
}
.avatar.me {
  background: var(--ci-text);
  color: #fff;
}
.avatar.bot {
  background: var(--ci-gradient);
  color: #fff;
  box-shadow: 0 3px 10px rgba(0, 168, 112, 0.3);
}
.bubble {
  max-width: 72%;
  background: var(--ci-surface-2);
  border: 1px solid var(--ci-border);
  padding: 11px 16px;
  border-radius: 4px 16px 16px 16px;
  line-height: 1.75;
  white-space: pre-wrap;
  word-break: break-word;
  color: var(--ci-text-2);
  font-size: 14px;
}
.bubble-row.mine .bubble {
  background: var(--ci-primary-soft);
  border-color: rgba(0, 168, 112, 0.25);
  color: #0c3b28;
  border-radius: 16px 4px 16px 16px;
}
.caret {
  display: inline-block;
  width: 2px;
  height: 15px;
  background: var(--ci-primary);
  animation: blink 0.8s infinite;
  vertical-align: middle;
  margin-left: 2px;
}
@keyframes blink {
  50% {
    opacity: 0;
  }
}
.typing {
  color: var(--ci-text-3);
  font-size: 13px;
}

/* ---------- 输入区 ---------- */
.input-bar {
  flex-shrink: 0;
  border-top: 1px solid var(--ci-border);
  padding-top: 12px;
}
.err {
  margin-bottom: 8px;
}
.input-row {
  display: flex;
  gap: 12px;
  align-items: flex-end;
}
.btns {
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 8px;
  flex-shrink: 0;
}
/* 发送 / 结束 / 查看报告 统一等宽 */
.btns .el-button {
  width: 100%;
  margin-left: 0;
}

/* ---------- 判题条 ---------- */
.judge-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 14px;
  margin-bottom: 14px;
  background: #fdf6e8;
  border: 1px solid rgba(217, 119, 6, 0.22);
  border-radius: var(--ci-radius-sm);
  font-size: 13px;
  color: var(--ci-text-2);
  position: sticky;
  top: 0;
  z-index: 1;
}
.judge-cases {
  font-weight: 600;
}
.judge-spinner {
  width: 14px;
  height: 14px;
  border: 2px solid var(--ci-warning);
  border-top-color: transparent;
  border-radius: 50%;
  animation: judge-spin 0.8s linear infinite;
}
@keyframes judge-spin {
  to {
    transform: rotate(360deg);
  }
}
.judge-metric {
  color: var(--ci-text-3);
}
.judge-detail {
  margin: -6px 0 14px;
  padding: 10px 14px;
  border: 1px solid rgba(229, 72, 77, 0.25);
  border-radius: var(--ci-radius-sm);
  background: rgba(229, 72, 77, 0.05);
}
.judge-error {
  margin: 0;
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ci-danger);
  white-space: pre-wrap;
  word-break: break-word;
}

/* ---------- 算法侧栏 ---------- */
.coding {
  flex: 1 1 0;
  width: auto;
  height: 100%;
  display: flex;
  flex-direction: column;
  min-width: 420px;
  min-height: 0;
  overflow: hidden;
  background: var(--ci-bg-soft);
}
.coding-head {
  flex-shrink: 0;
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  color: var(--ci-text);
}
.coding-title {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.coding-head-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.coding-lang {
  flex-shrink: 0;
  margin: 10px 0;
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 13px;
  color: var(--ci-text-2);
}
.lang-label {
  color: var(--ci-text-3);
  font-size: 12px;
}
.lang-select {
  width: 108px;
}
.lang-select :deep(.el-select__placeholder) {
  left: 20%;
  width: 80%;
  text-align: center;
}
.code-actions {
  margin-left: auto;
  display: flex;
  gap: 6px;
}
.code-actions .el-button + .el-button {
  margin-left: 0;
}
.editor {
  flex: 1;
  height: auto;
  min-height: 0;
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  overflow: hidden;
}
.coding-btns {
  flex-shrink: 0;
  margin-top: 12px;
  display: flex;
  justify-content: flex-end;
  gap: 10px;
}
.coding-lock-tip {
  flex-shrink: 0;
  margin-top: 10px;
  padding: 8px 12px;
  border-radius: var(--ci-radius-sm);
  background: var(--ci-primary-soft);
  border: 1px solid rgba(0, 168, 112, 0.22);
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--ci-primary-strong);
}
.coding-once-hint {
  flex-shrink: 0;
  margin-top: 10px;
  font-size: 12.5px;
  line-height: 1.6;
  color: var(--ci-text-3);
}
.self-test {
  flex-shrink: 0;
  margin-top: 10px;
  padding: 10px 14px;
  border-radius: var(--ci-radius-sm);
  border: 1px solid var(--ci-border);
  background: var(--ci-bg-soft);
}
.self-test.ok {
  border-color: rgba(0, 168, 112, 0.3);
}
.self-test-head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.self-test-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ci-text);
}
.self-test-cases {
  font-size: 12px;
  color: var(--ci-text-2);
}
.self-test-note {
  margin-left: auto;
  font-size: 11.5px;
  color: var(--ci-text-3);
}
.self-test pre {
  margin: 6px 0 0;
}
.loading {
  min-height: 300px;
}
.load-error {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 400px;
}
.load-error-btns {
  display: flex;
  gap: 10px;
}

@media (max-width: 1020px) {
  .room {
    height: auto;
    min-height: 100vh;
    overflow: visible;
  }
  .main-area {
    flex-direction: column;
    overflow: visible;
  }
  .messages {
    min-height: 340px;
  }
  .chat,
  .coding {
    flex: none;
  }
  .coding {
    width: 100%;
    min-width: 0;
    height: auto;
    overflow: visible;
  }
  .editor {
    flex: none;
    height: 300px;
  }
  .stage-steps .step-name {
    display: none;
  }
}
</style>
