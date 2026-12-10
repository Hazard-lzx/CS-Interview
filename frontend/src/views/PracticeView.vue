<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { judgeApi, questionApi, quizApi } from '@/api'
import { isAuthRedirecting } from '@/api/http'
import type {
  JudgeResultVO,
  ObjectiveSubmitVO,
  QuestionDetailVO,
  QuizEvaluationVO,
} from '@/types'
import { loadMonaco } from '@/utils/monacoLoader'
import { loadCodeDrafts, persistCodeDrafts } from '@/utils/codeDraft'
import { checkAiReady, ensureAiReady } from '@/utils/aiReady'

const props = defineProps<{ id: string }>()
const router = useRouter()
const route = useRoute()
const questionId = computed(() => Number(props.id))

const DIFF_LABEL: Record<number, string> = { 1: '简单', 2: '中等', 3: '困难' }
const TYPE_LABEL: Record<number, string> = { 1: '选择题', 2: '简答题', 3: '算法题' }

const q = ref<QuestionDetailVO | null>(null)
const loading = ref(true)

/* ---------------- 选择题 ---------------- */
const optionKey = ref('')
const submitting = ref(false)
const objectiveResult = ref<ObjectiveSubmitVO | null>(null)
const startAt = ref(0)

/* ---------------- 简答题 ---------------- */
const answer = ref('')
const evaluating = ref(false)
const evaluation = ref<QuizEvaluationVO | null>(null)
let evalTimer: ReturnType<typeof setTimeout> | null = null
/** 最近一次成功提交的简答内容，避免提交后离开仍提示未提交 */
const essaySubmittedAnswer = ref('')
/** 简答草稿自动保存防抖 */
let essayDraftTimer: ReturnType<typeof setTimeout> | null = null

const ESSAY_DRAFT_PREFIX = 'cs_essay_draft:'

function loadEssayDraft(id: number): string {
  try {
    return localStorage.getItem(ESSAY_DRAFT_PREFIX + id) || ''
  } catch {
    return ''
  }
}

function persistEssayDraft(id: number, text: string) {
  try {
    const key = ESSAY_DRAFT_PREFIX + id
    if (text.trim()) localStorage.setItem(key, text)
    else localStorage.removeItem(key)
  } catch {
    /* 存储不可用时忽略，不影响作答 */
  }
}

function clearEssayDraft(id: number) {
  try {
    localStorage.removeItem(ESSAY_DRAFT_PREFIX + id)
  } catch {
    /* ignore */
  }
}

/** 简答草稿落盘：未提交内容写本地，已提交/空白则清掉残留 */
function flushEssayDraft() {
  if (essayDraftTimer) {
    clearTimeout(essayDraftTimer)
    essayDraftTimer = null
  }
  if (!isEssay.value) return
  const id = questionId.value
  if (!answer.value.trim() || answer.value === essaySubmittedAnswer.value) {
    clearEssayDraft(id)
  } else {
    persistEssayDraft(id, answer.value)
  }
}

function onEssayInput() {
  if (essayDraftTimer) clearTimeout(essayDraftTimer)
  essayDraftTimer = setTimeout(() => {
    essayDraftTimer = null
    flushEssayDraft()
  }, 400)
}

/** 简答有未提交内容（草稿会保留，但仍提示避免误以为已提交） */
const hasDirtyAnswer = computed(
  () => isEssay.value && answer.value.trim() !== '' && answer.value !== essaySubmittedAnswer.value,
)
/** 进入简答题时预检 AI Key，提前提示而不是提交后才拦 */
const aiReady = ref<boolean | null>(null)

/* ---------------- 算法题 ---------------- */
const LANGS = [
  { value: 'java', label: 'Java' },
  { value: 'python3', label: 'Python 3' },
  { value: 'javascript', label: 'JavaScript' },
]
const MONACO_LANG: Record<string, string> = { java: 'java', python3: 'python', javascript: 'javascript' }
const language = ref('java')
const code = ref('')
/** 各语言草稿（内存态，切换语言不丢代码） */
const drafts = ref<Record<string, string>>({})
/** 已保存到本地的草稿基线，内容与之一致时不提示未保存 */
const savedDrafts = ref<Record<string, string>>({})
/** 各语言最近一次成功提交的代码，用于避免提交后离开仍提示未提交 */
const submittedDrafts = ref<Record<string, string>>({})
/** 切换前的语言，用于取消切换时回滚 */
const prevLanguage = ref('java')
const editorEl = ref<HTMLDivElement>()
let editor: import('monaco-editor').editor.IStandaloneCodeEditor | null = null
/** Monaco 按需加载后的模块引用（选择题不加载） */
let monacoApi: typeof import('monaco-editor') | null = null
const judgeSubmitting = ref(false)
const judgeResult = ref<JudgeResultVO | null>(null)
let judgeTimer: ReturnType<typeof setTimeout> | null = null
/** 页面是否已卸载：阻止 in-flight 请求返回后继续排下一轮轮询 */
let disposed = false

const isChoice = computed(() => q.value?.type === 1)
const isEssay = computed(() => q.value?.type === 2)
const isCoding = computed(() => q.value?.type === 3)

/** 知识点名称与 ID 同序，供 chip 深链 */
const kpEntries = computed(() => {
  const names = q.value?.kpNames || []
  const ids = q.value?.kpIds || []
  return names.map((name, i) => ({ id: ids[i], name }))
})

function goKp(id: number | undefined, name: string) {
  const query: Record<string, string> = { tab: 'bank', kpName: name }
  if (id != null) query.kpId = String(id)
  else query.keyword = name
  router.push({ path: '/practice', query })
}

/** 本地草稿作用域：按题目隔离 */
function draftScope(id: number): string {
  return `practice:${id}`
}

let loadToken = 0

/** 清掉上一题的评分/判题轮询，避免旧计时器把结果写进新题 */
function clearPollTimers() {
  if (evalTimer) {
    clearTimeout(evalTimer)
    evalTimer = null
  }
  if (judgeTimer) {
    clearTimeout(judgeTimer)
    judgeTimer = null
  }
}

async function load() {
  const token = ++loadToken
  const id = questionId.value
  clearPollTimers()
  evaluating.value = false
  judgeSubmitting.value = false
  submitting.value = false
  aiReady.value = null
  loading.value = true
  q.value = null
  drafts.value = {}
  savedDrafts.value = {}
  submittedDrafts.value = {}
  code.value = ''
  try {
    const detail = await questionApi.detail(id)
    if (token !== loadToken) return
    q.value = detail
    startAt.value = Date.now()
    objectiveResult.value = null
    evaluation.value = null
    judgeResult.value = null
    optionKey.value = ''
    answer.value = detail.type === 2 ? loadEssayDraft(id) : ''
    essaySubmittedAnswer.value = ''
    language.value = detail.language && LANGS.some((l) => l.value === detail.language)
      ? detail.language
      : 'java'
    prevLanguage.value = language.value
    // 恢复该题目本地保存过的草稿
    const saved = loadCodeDrafts(draftScope(id))
    drafts.value = { ...saved }
    savedDrafts.value = { ...saved }
    if (detail.type === 2) {
      void checkEssayAiReady(id, token)
    }
    if (detail.type === 3) {
      // 只有算法题才加载 Monaco（约 3MB+），选择题/简答题零成本
      const monaco = await loadMonaco()
      if (token !== loadToken) return
      monacoApi = monaco
      await nextTick()
      if (token !== loadToken || !editorEl.value) return
      editor?.dispose()
      const initial = drafts.value[language.value] !== undefined
        ? drafts.value[language.value]
        : starterFor(language.value)
      editor = monaco.editor.create(editorEl.value, {
        value: initial,
        language: MONACO_LANG[language.value] || 'java',
        minimap: { enabled: false },
        automaticLayout: true,
        fontSize: 13,
        scrollBeyondLastLine: false,
        theme: 'vs',
      })
      editor.onDidChangeModelContent(() => {
        code.value = editor!.getValue()
      })
      code.value = initial
    }
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (token === loadToken) loading.value = false
  }
}

/** 简答题提前检查 AI Key；切题后旧结果直接丢弃 */
async function checkEssayAiReady(id: number, token: number) {
  const ready = await checkAiReady()
  if (disposed || token !== loadToken || questionId.value !== id) return
  aiReady.value = ready
}

function goBackBank() {
  const back = window.history.state?.back
  // 从题库（含筛选/页码 query）进来的，走历史返回以保留条件
  if (typeof back === 'string' && (back === '/practice' || back.startsWith('/practice?'))) {
    router.back()
  } else {
    router.push('/practice')
  }
}

function queryNum(key: string): number | undefined {
  const v = route.query[key]
  if (typeof v !== 'string' || v === '') return undefined
  const n = Number(v)
  return Number.isFinite(n) ? n : undefined
}

/* 下一题：沿用当前岗位/难度/知识点筛选，排除当前题，并启用弱项优先 */
const nextLoading = ref(false)

async function nextQuestion() {
  if (nextLoading.value) return
  const current = q.value
  if (!current) return
  nextLoading.value = true
  try {
    const positionType =
      (typeof route.query.positionType === 'string' && route.query.positionType) ||
      current.positionType ||
      undefined
    const list = await questionApi.random({
      type: current.type,
      count: 1,
      positionType,
      difficulty: queryNum('difficulty'),
      kpId: queryNum('kpId'),
      excludeIds: String(current.id),
      // 刷题“随机下一题”要覆盖整个筛选池，不能被弱项优先锁到仅有的几道题
      weakRatio: 0,
    })
    const first = list?.[0]
    if (first?.questionId) {
      router.replace({ path: `/practice/${first.questionId}`, query: route.query })
      return
    }
    ElMessage.warning('暂时没有更多同类题目')
  } catch {
    /* 拦截器已提示 */
  } finally {
    nextLoading.value = false
  }
}

/* ---------------- 提交：选择题 ---------------- */
async function submitObjective() {
  if (!optionKey.value) {
    ElMessage.warning('请先选择一个选项')
    return
  }
  const qid = questionId.value
  submitting.value = true
  try {
    const vo = await quizApi.submitObjective({
      questionId: qid,
      optionKey: optionKey.value,
      durationMs: Date.now() - startAt.value,
    })
    if (questionId.value !== qid) return
    objectiveResult.value = vo
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (questionId.value === qid) submitting.value = false
  }
}

/* ---------------- 提交：简答题（轮询 AI 评分） ---------------- */
async function submitEssay() {
  if (!answer.value.trim()) {
    ElMessage.warning('请先作答')
    return
  }
  if (!(await ensureAiReady('提交 AI 简答评分'))) return
  const qid = questionId.value
  const submittedText = answer.value
  evaluating.value = true
  evaluation.value = null
  try {
    const vo = await quizApi.submitEssay({
      questionId: qid,
      answer: submittedText,
      durationMs: Date.now() - startAt.value,
    })
    // 提交成功即已落库：清本地草稿，并记录基线避免离开时误提示
    clearEssayDraft(qid)
    if (essayDraftTimer) {
      clearTimeout(essayDraftTimer)
      essayDraftTimer = null
    }
    if (questionId.value !== qid) return
    essaySubmittedAnswer.value = submittedText
    pollEvaluation(vo.evaluationId, 0, qid)
  } catch {
    if (questionId.value === qid) evaluating.value = false
  }
}

function pollEvaluation(evalId: number, round: number, qid: number) {
  if (disposed || questionId.value !== qid) return
  if (round > 90) {
    evaluating.value = false
    ElMessage.error('评分超时，请稍后在刷题记录中查看')
    return
  }
  evalTimer = setTimeout(async () => {
    if (disposed || questionId.value !== qid) return
    try {
      const vo = await quizApi.evaluation(evalId)
      if (disposed || questionId.value !== qid) return
      if (vo.status === 'DONE' || vo.status === 'FAILED') {
        evaluation.value = vo
        evaluating.value = false
        if (vo.status === 'FAILED') ElMessage.error(vo.error || 'AI 评分失败')
        return
      }
      pollEvaluation(evalId, round + 1, qid)
    } catch {
      if (!disposed && questionId.value === qid) evaluating.value = false
    }
  }, 2000)
}

/* ---------------- 提交：算法题（轮询判题） ---------------- */
function submitCode() {
  if (!code.value.trim()) {
    ElMessage.warning('请先编写代码')
    return
  }
  const qid = questionId.value
  judgeSubmitting.value = true
  judgeResult.value = null
  const submitted = code.value
  const submittedLang = language.value
  judgeApi
    .submit({ questionId: qid, language: submittedLang, code: submitted })
    .then((vo) => {
      if (questionId.value !== qid) return
      submittedDrafts.value[submittedLang] = submitted
      pollJudge(vo.submissionNo, 0, qid)
    })
    .catch(() => {
      if (questionId.value === qid) judgeSubmitting.value = false
    })
}

function pollJudge(submissionNo: string, round: number, qid: number) {
  if (disposed || questionId.value !== qid) return
  if (round > 60) {
    judgeSubmitting.value = false
    ElMessage.error('判题超时')
    return
  }
  judgeTimer = setTimeout(async () => {
    if (disposed || questionId.value !== qid) return
    try {
      const vo = await judgeApi.get(submissionNo)
      if (disposed || questionId.value !== qid) return
      if (vo.status === 'FINISHED' || vo.status === 'FAILED') {
        judgeResult.value = vo
        judgeSubmitting.value = false
        return
      }
      pollJudge(submissionNo, round + 1, qid)
    } catch {
      if (!disposed && questionId.value === qid) judgeSubmitting.value = false
    }
  }, 2000)
}

/** 当前语言的 LeetCode 风格默认骨架（无元数据时为空串） */
function starterFor(lang: string): string {
  return q.value?.codeMetas?.[lang]?.starterCode ?? ''
}

/** 当前编辑器内容是否相对初始代码有改动（已保存/已提交的代码不算） */
const hasDirtyCode = computed(() => {
  if (!editor) return false
  // 读取 code.value 建立响应式依赖；编辑器变更时该 ref 会同步更新
  const val = code.value
  return (
    val.trim() !== '' &&
    val !== starterFor(language.value) &&
    val !== savedDrafts.value[language.value] &&
    val !== submittedDrafts.value[language.value]
  )
})

/** 切换语言：先保存当前语言草稿，再恢复目标语言草稿（无草稿用初始代码） */
function onLangChange(next: string) {
  const prev = prevLanguage.value
  if (next === prev) return
  const current = editor?.getValue() ?? code.value
  drafts.value[prev] = current
  if (!editor?.getModel()) {
    prevLanguage.value = next
    return
  }
  monacoApi?.editor.setModelLanguage(editor.getModel()!, MONACO_LANG[next] || 'java')
  const nextValue = drafts.value[next] !== undefined ? drafts.value[next] : starterFor(next)
  editor.setValue(nextValue)
  code.value = nextValue
  drafts.value[next] = nextValue
  prevLanguage.value = next
}

/** 保存当前语言代码到本地草稿 */
function saveCode() {
  if (!editor) return
  drafts.value[language.value] = editor.getValue()
  persistCodeDrafts(draftScope(questionId.value), drafts.value)
  savedDrafts.value = { ...drafts.value }
  ElMessage.success('代码已保存')
}

/** 重置为当前语言的初始代码 */
async function resetCode() {
  if (!editor) return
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
  persistCodeDrafts(draftScope(questionId.value), drafts.value)
  savedDrafts.value = { ...drafts.value }
  ElMessage.success('已重置为初始代码')
}

function onBeforeUnload(e: BeforeUnloadEvent) {
  flushEssayDraft()
  if (!hasDirtyCode.value && !hasDirtyAnswer.value) return
  e.preventDefault()
  e.returnValue = ''
}

/** 离开/同路由切题前的未保存确认 */
async function confirmUnsaved(action: 'leave' | 'switch'): Promise<boolean> {
  // 登录失效的强制跳转直接放行，避免用户被困在当前页
  if (isAuthRedirecting()) return true
  flushEssayDraft()
  if (!hasDirtyCode.value && !hasDirtyAnswer.value) return true
  const switching = action === 'switch'
  try {
    await ElMessageBox.confirm(
      switching
        ? '当前题目还有未保存的代码或未提交的作答，确定切换到下一题？'
        : '当前题目还有未保存的代码或未提交的作答，确定离开？',
      switching ? '切换题目' : '离开页面',
      {
        type: 'warning',
        confirmButtonText: switching ? '切换' : '离开',
        cancelButtonText: '继续作答',
      },
    )
    return true
  } catch {
    return false
  }
}

onBeforeRouteLeave(() => confirmUnsaved('leave'))

// 同路由只改参数时不会触发 onBeforeRouteLeave，需要单独拦截（如“随机下一题”）
onBeforeRouteUpdate(async (to) => {
  if (String(to.params.id) === props.id) return true
  return confirmUnsaved('switch')
})

const JUDGE_RESULT_TAG: Record<string, string> = {
  AC: 'success',
  WA: 'warning',
  TLE: 'warning',
  MLE: 'warning',
  CE: 'info',
  RE: 'danger',
  SE: 'danger',
}

onMounted(() => {
  load()
  window.addEventListener('beforeunload', onBeforeUnload)
})

// 同一组件内只改路由参数时 onMounted 不会重跑：监听 id 重新加载并重建编辑器
watch(
  () => props.id,
  () => {
    editor?.dispose()
    editor = null
    load()
  },
)
onBeforeUnmount(() => {
  disposed = true
  window.removeEventListener('beforeunload', onBeforeUnload)
  flushEssayDraft()
  clearPollTimers()
  editor?.dispose()
  editor = null
})
</script>

<template>
  <div class="page" v-loading="loading">
    <!-- 顶部工具条常驻：即使题目加载失败也能返回题库 -->
    <div class="topbar">
      <button class="back" title="返回题库" @click="goBackBank">←</button>
      <span class="crumb">刷题 / {{ q ? TYPE_LABEL[q.type] : '题目详情' }}</span>
      <el-button v-if="q" class="next-btn" plain :loading="nextLoading" :disabled="nextLoading" @click="nextQuestion">随机下一题 →</el-button>
    </div>

    <template v-if="q">
      <!-- 双栏工作台：左题述 · 右作答 -->
      <div class="workbench">
        <aside class="card desc-panel">
          <div class="head-tags">
            <span class="type-chip" :data-t="q.type">{{ TYPE_LABEL[q.type] }}</span>
            <span class="diff-chip" :data-d="q.difficulty">{{ DIFF_LABEL[q.difficulty] }}</span>
            <span
              v-for="kp in kpEntries"
              :key="kp.id ?? kp.name"
              class="kp kp-link"
              @click="goKp(kp.id, kp.name)"
              >{{ kp.name }}</span
            >
          </div>
          <h1 class="qtitle">#{{ q.id }} · {{ q.title }}</h1>
          <pre class="content">{{ q.content || q.title }}</pre>

          <div v-if="isCoding && q.sampleCases?.length" class="cases">
            <div v-for="(c, i) in q.sampleCases" :key="i" class="case">
              <div class="case-title">示例 {{ i + 1 }}</div>
              <div class="case-io">
                <div class="io-row"><span class="io-key">输入</span><pre>{{ c.input }}</pre></div>
                <div class="io-row"><span class="io-key">输出</span><pre>{{ c.expectedOutput }}</pre></div>
              </div>
            </div>
          </div>
        </aside>

        <section class="work-col">
          <!-- 选择题 -->
          <template v-if="isChoice">
            <div class="card block">
              <div class="work-label">作答区</div>
              <el-radio-group v-model="optionKey" :disabled="!!objectiveResult" class="options" data-testid="options">
                <label
                  v-for="opt in q.options || []"
                  :key="opt.optionKey"
                  class="opt"
                  :class="{
                    selected: optionKey === opt.optionKey,
                    correct: objectiveResult && opt.optionKey === objectiveResult.correctOptionKey,
                    wrong: objectiveResult && optionKey === opt.optionKey && !objectiveResult.isCorrect,
                  }"
                >
                  <input
                    type="radio"
                    :value="opt.optionKey"
                    :disabled="!!objectiveResult"
                    v-model="optionKey"
                    class="opt-radio"
                  />
                  <span class="opt-key">{{ opt.optionKey }}</span>
                  <span class="opt-text">{{ opt.content }}</span>
                </label>
              </el-radio-group>
              <div class="actions" v-if="!objectiveResult">
                <el-button type="primary" size="large" :loading="submitting" data-testid="submit-choice" @click="submitObjective"
                  >提交答案</el-button
                >
              </div>
            </div>
            <div v-if="objectiveResult" class="card block result" :class="objectiveResult.isCorrect ? 'ok' : 'bad'" data-testid="choice-result">
              <div class="result-head">
                <span class="result-icon">{{ objectiveResult.isCorrect ? '✓' : '✕' }}</span>
                <div>
                  <div class="result-title">{{ objectiveResult.isCorrect ? '回答正确' : '回答错误' }}</div>
                  <div class="result-sub">正确答案：{{ objectiveResult.correctOptionKey }}</div>
                </div>
              </div>
              <div v-if="objectiveResult.analysis" class="analysis">
                <b>解析</b>
                <p>{{ objectiveResult.analysis }}</p>
              </div>
              <div class="actions">
                <el-button type="primary" :loading="nextLoading" :disabled="nextLoading" @click="nextQuestion">下一题 →</el-button>
              </div>
            </div>
          </template>

          <!-- 简答题 -->
          <template v-else-if="isEssay">
            <div class="card block">
              <div class="work-label">作答区</div>
              <el-alert
                v-if="aiReady === false"
                class="ai-tip"
                type="warning"
                :closable="false"
                show-icon
                title="当前没有默认可用的 AI Key，提交后无法评分"
              >
                <template #default>
                  请先在「模型配置」添加 Key 并设为默认；当前作答会自动保存为本地草稿。
                </template>
              </el-alert>
              <el-input
                v-model="answer"
                type="textarea"
                :rows="12"
                placeholder="写下你的答案，AI 将从要点覆盖、深度、准确性多维度评分"
                :disabled="evaluating"
                @input="onEssayInput"
                @blur="flushEssayDraft"
              />
              <div class="actions actions-right">
                <el-button type="primary" size="large" :loading="evaluating" data-testid="submit-essay" @click="submitEssay">
                  {{ evaluating ? 'AI 评分中…' : '提交评分' }}
                </el-button>
              </div>
            </div>
            <div v-if="evaluation" class="card block" data-testid="essay-result">
              <template v-if="evaluation.status === 'DONE'">
                <div class="score-row">
                  <div class="score-ring">
                    <span class="score-num">{{ evaluation.score }}</span>
                    <span class="score-unit">分</span>
                  </div>
                  <el-tag
                    size="large"
                    effect="dark"
                    :type="evaluation.verdict === 'correct' ? 'success' : evaluation.verdict === 'partial' ? 'warning' : 'danger'"
                  >
                    {{ { correct: '优秀', partial: '部分命中', wrong: '未掌握' }[evaluation.verdict || ''] || evaluation.verdict }}
                  </el-tag>
                </div>
                <div class="kp-row" v-if="evaluation.keyPointsHit?.length">
                  <b>命中要点</b>
                  <div class="kp-wrap">
                    <span v-for="k in evaluation.keyPointsHit" :key="k" class="kp good">{{ k }}</span>
                  </div>
                </div>
                <div class="kp-row" v-if="evaluation.keyPointsMissed?.length">
                  <b>遗漏要点</b>
                  <div class="kp-wrap">
                    <span v-for="k in evaluation.keyPointsMissed" :key="k" class="kp bad">{{ k }}</span>
                  </div>
                </div>
                <div class="kp-row" v-if="evaluation.errorTags?.length">
                  <b>弱点标签</b>
                  <div class="kp-wrap">
                    <span v-for="k in evaluation.errorTags" :key="k" class="kp warn">{{ k }}</span>
                  </div>
                </div>
                <div v-if="evaluation.suggestion" class="analysis">
                  <b>建议</b>
                  <p>{{ evaluation.suggestion }}</p>
                </div>
                <div class="actions"><el-button type="primary" :loading="nextLoading" :disabled="nextLoading" @click="nextQuestion">下一题 →</el-button></div>
              </template>
              <el-empty v-else :description="evaluation.error || '评分失败'">
                <el-button size="small" @click="router.push('/profile')">去模型配置</el-button>
              </el-empty>
            </div>
          </template>

          <!-- 算法题 -->
          <template v-else>
            <div class="editor-toolbar card">
              <el-select v-model="language" style="width: 150px" @change="onLangChange">
                <el-option v-for="l in LANGS" :key="l.value" :value="l.value" :label="l.label" />
              </el-select>
              <div class="code-actions">
                <el-button class="soft-red-btn" type="danger" @click="resetCode">重置</el-button>
                <el-button class="soft-green-btn" type="success" @click="saveCode">保存</el-button>
              </div>
              <span class="limits"
                >⏱ {{ ((q.timeLimitMs || 2000) / 1000).toFixed(1) }}s · 💾
                {{ Math.round((q.memoryLimitKb || 262144) / 1024) }}MB</span
              >
              <el-button
                type="primary"
                :loading="judgeSubmitting"
                data-testid="submit-code"
                @click="submitCode"
                >提交判题</el-button
              >
            </div>
            <div ref="editorEl" class="editor" data-testid="monaco-editor" />
            <div v-if="judgeResult" class="card block judge" data-testid="judge-result">
              <div class="score-row">
                <el-tag :type="(JUDGE_RESULT_TAG[judgeResult.result || ''] as any) || 'info'" size="large" effect="dark">
                  {{ judgeResult.result || judgeResult.status }}
                </el-tag>
                <span v-if="judgeResult.passedCases !== undefined" class="sub">
                  通过 {{ judgeResult.passedCases }}/{{ judgeResult.totalCases }} 用例
                  <template v-if="judgeResult.maxTimeMs !== undefined">
                    · {{ judgeResult.maxTimeMs }}ms · {{ Math.round((judgeResult.maxMemoryKb || 0) / 1024) }}MB
                  </template>
                </span>
              </div>
              <pre v-if="judgeResult.compileError" class="analysis err">编译错误：
{{ judgeResult.compileError }}</pre>
              <pre v-else-if="judgeResult.runtimeError" class="analysis err">运行错误：
{{ judgeResult.runtimeError }}</pre>
              <pre
                v-else-if="judgeResult.failedCase && judgeResult.result === 'WA'"
                class="analysis err"
                >失败用例 #{{ (judgeResult.failedCase as any).caseIndex }}（{{ (judgeResult.failedCase as any).isSample ? '示例' : '隐藏' }}）
输入：{{ (judgeResult.failedCase as any).input ?? '(隐藏)' }}
期望：{{ (judgeResult.failedCase as any).expected ?? '(隐藏)' }}
实际：{{ (judgeResult.failedCase as any).actual ?? '(隐藏)' }}</pre
              >
              <div class="actions"><el-button type="primary" :loading="nextLoading" :disabled="nextLoading" @click="nextQuestion">换一题 →</el-button></div>
            </div>
          </template>
        </section>
      </div>
    </template>
    <el-empty v-else-if="!loading" description="题目不存在或已下架" />
  </div>
</template>

<style scoped>
.page {
  max-width: var(--ci-page-max);
  height: 100vh;
  box-sizing: border-box;
  margin: 0 auto;
  padding: 22px 24px 24px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.card {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 20px 22px;
}

/* ---------- 顶部工具条 ---------- */
.topbar {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 16px;
  flex-shrink: 0;
}
.back {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  border: 1px solid var(--ci-border);
  background: var(--ci-surface);
  color: var(--ci-text-2);
  font-size: 16px;
  cursor: pointer;
  transition: all 0.2s ease;
  flex-shrink: 0;
}
.back:hover {
  color: var(--ci-text);
  border-color: var(--ci-border-strong);
}
.crumb {
  font-size: 13px;
  color: var(--ci-text-3);
}
.next-btn {
  margin-left: auto;
}

/* ---------- 双栏工作台 ---------- */
.workbench {
  display: grid;
  grid-template-columns: minmax(340px, 480px) 1fr;
  gap: 16px;
  flex: 1;
  min-height: 0;
}
.desc-panel {
  height: 100%;
  box-sizing: border-box;
  overflow-y: auto;
}
.work-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
  height: 100%;
  box-sizing: border-box;
  overflow-y: auto;
  padding-right: 6px;
}
.work-label {
  font-size: 12px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.08em;
  color: var(--ci-text-3);
  margin-bottom: 14px;
}
.ai-tip {
  margin-bottom: 14px;
}

/* ---------- 题目信息 ---------- */
.head-tags {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
  flex-wrap: wrap;
}
.type-chip {
  padding: 2px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  background: rgba(2, 132, 199, 0.08);
  border: 1px solid rgba(2, 132, 199, 0.25);
  color: var(--ci-info);
}
.type-chip[data-t='2'] {
  background: rgba(0, 168, 112, 0.08);
  border-color: rgba(0, 168, 112, 0.28);
  color: var(--ci-primary-strong);
}
.type-chip[data-t='3'] {
  background: rgba(217, 119, 6, 0.08);
  border-color: rgba(217, 119, 6, 0.28);
  color: var(--ci-warning);
}
.diff-chip {
  padding: 2px 12px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
}
.diff-chip[data-d='1'] {
  background: rgba(52, 211, 153, 0.1);
  color: var(--ci-success);
}
.diff-chip[data-d='2'] {
  background: rgba(251, 191, 36, 0.1);
  color: var(--ci-warning);
}
.diff-chip[data-d='3'] {
  background: rgba(248, 113, 113, 0.1);
  color: var(--ci-danger);
}
.kp {
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  color: var(--ci-text-2);
  background: rgba(148, 163, 184, 0.1);
  border: 1px solid rgba(148, 163, 184, 0.16);
}
.kp-link {
  cursor: pointer;
  transition: all 0.18s ease;
}
.kp-link:hover {
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
  border-color: rgba(0, 168, 112, 0.45);
}
.qtitle {
  margin: 0 0 14px;
  font-size: 20px;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--ci-text);
  line-height: 1.4;
}
.content {
  white-space: pre-wrap;
  word-break: break-word;
  margin: 0;
  font-family: inherit;
  font-size: 14.5px;
  line-height: 1.85;
  color: var(--ci-text-2);
}

/* ---------- 通用 ---------- */
.block {
  margin-bottom: 0;
}
.actions {
  margin-top: 18px;
  display: flex;
  gap: 10px;
}
/* 简答题：提交评分按钮靠右 */
.actions-right {
  justify-content: flex-end;
}
.analysis {
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  padding: 14px 16px;
  line-height: 1.75;
  white-space: pre-wrap;
  color: var(--ci-text-2);
  font-size: 14px;
}
.analysis b {
  display: block;
  margin-bottom: 6px;
  color: var(--ci-text);
}
.analysis p {
  margin: 0;
}
.analysis.err {
  color: var(--ci-danger);
  border-color: rgba(248, 113, 113, 0.25);
}

/* ---------- 选择题 ---------- */
.options {
  display: flex;
  flex-direction: column;
  gap: 12px;
  width: 100%;
}
.opt {
  display: flex;
  align-items: center;
  gap: 14px;
  width: 100%;
  max-width: 100%;
  box-sizing: border-box;
  position: relative;
  padding: 14px 18px;
  border-radius: var(--ci-radius-sm);
  border: 1px solid var(--ci-border);
  background: var(--ci-bg-soft);
  cursor: pointer;
  transition: all 0.2s ease;
}
.opt:hover {
  border-color: rgba(0, 168, 112, 0.45);
}
.opt.selected {
  border-color: var(--ci-primary);
  background: var(--ci-primary-soft);
  box-shadow: 0 0 0 1px var(--ci-primary) inset;
}
.opt.correct {
  border-color: var(--ci-success);
  background: rgba(22, 163, 74, 0.07);
}
.opt.wrong {
  border-color: var(--ci-danger);
  background: rgba(229, 72, 77, 0.06);
}
.opt-radio {
  position: absolute;
  opacity: 0;
  pointer-events: none;
}
.opt-key {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  background: var(--ci-surface-3);
  color: var(--ci-text-2);
  font-weight: 700;
  font-size: 13px;
  flex-shrink: 0;
  transition: all 0.2s ease;
}
.opt.selected .opt-key {
  background: var(--ci-gradient);
  color: #fff;
}
.opt.correct .opt-key {
  background: var(--ci-success);
  color: #fff;
}
.opt.wrong .opt-key {
  background: var(--ci-danger);
  color: #fff;
}
.opt-text {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  line-height: 1.6;
  color: var(--ci-text-2);
  white-space: normal;
  overflow-wrap: anywhere;
  word-break: break-word;
}

/* 选择题结果 */
.result.ok {
  border-color: rgba(52, 211, 153, 0.35);
}
.result.bad {
  border-color: rgba(248, 113, 113, 0.35);
}
.result-head {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 14px;
}
.result-icon {
  display: grid;
  place-items: center;
  width: 46px;
  height: 46px;
  border-radius: 14px;
  font-size: 22px;
  font-weight: 800;
}
.result.ok .result-icon {
  background: rgba(52, 211, 153, 0.14);
  color: var(--ci-success);
}
.result.bad .result-icon {
  background: rgba(248, 113, 113, 0.14);
  color: var(--ci-danger);
}
.result-title {
  font-size: 17px;
  font-weight: 700;
  color: var(--ci-text);
}
.result-sub {
  font-size: 13px;
  color: var(--ci-text-3);
  margin-top: 3px;
}

/* ---------- 简答/判题结果 ---------- */
.score-row {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 16px;
}
.score-ring {
  display: flex;
  align-items: baseline;
  gap: 3px;
  padding: 10px 20px;
  border-radius: var(--ci-radius-sm);
  background: var(--ci-primary-soft);
  border: 1px solid rgba(0, 168, 112, 0.28);
}
.score-num {
  font-size: 34px;
  font-weight: 800;
  line-height: 1;
  background: var(--ci-gradient);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}
.score-unit {
  font-size: 13px;
  color: var(--ci-text-3);
}
.sub {
  color: var(--ci-text-2);
  font-size: 14px;
}
.kp-row {
  margin: 12px 0;
}
.kp-row b {
  display: block;
  margin-bottom: 8px;
  font-size: 13px;
  color: var(--ci-text);
}
.kp-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}
.kp.good {
  padding: 3px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  color: var(--ci-success);
  background: rgba(22, 163, 74, 0.08);
  border: 1px solid rgba(22, 163, 74, 0.22);
}
.kp.bad {
  padding: 3px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  color: var(--ci-danger);
  background: rgba(229, 72, 77, 0.07);
  border: 1px solid rgba(229, 72, 77, 0.2);
}
.kp.warn {
  padding: 3px 12px;
  border-radius: 999px;
  font-size: 12.5px;
  color: var(--ci-warning);
  background: rgba(217, 119, 6, 0.08);
  border: 1px solid rgba(217, 119, 6, 0.22);
}

/* ---------- 算法题 ---------- */
.editor-toolbar {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px 14px;
}
.code-actions {
  display: flex;
  gap: 6px;
}
.code-actions .el-button + .el-button {
  margin-left: 0;
}
.limits {
  color: var(--ci-text-3);
  font-size: 12.5px;
  flex: 1;
  min-width: 0;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.editor {
  height: calc(100vh - 220px);
  min-height: 420px;
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  overflow: hidden;
  background: var(--ci-surface);
}
.judge {
  margin-bottom: 0;
}
.case {
  margin-top: 16px;
}
.case-title {
  font-weight: 600;
  font-size: 13px;
  margin-bottom: 8px;
  color: var(--ci-text);
}
.case-io {
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  padding: 12px 14px;
}
.io-row {
  display: flex;
  gap: 12px;
  align-items: baseline;
}
.io-key {
  font-size: 11px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.06em;
  color: var(--ci-text-3);
  flex-shrink: 0;
  padding-top: 2px;
}
.io-row pre {
  margin: 4px 0;
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 13px;
  color: var(--ci-text-2);
  white-space: pre-wrap;
  word-break: break-all;
}
@media (max-width: 980px) {
  .page {
    height: auto;
    min-height: 100vh;
    overflow: visible;
  }
  .workbench {
    grid-template-columns: 1fr;
    flex: none;
    height: auto;
  }
  .desc-panel {
    height: auto;
    max-height: none;
    overflow: visible;
  }
  .work-col {
    height: auto;
    overflow: visible;
    padding-right: 0;
  }
}
</style>
