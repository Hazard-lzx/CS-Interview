<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { judgeApi, questionApi, quizApi } from '@/api'
import type {
  JudgeResultVO,
  ObjectiveSubmitVO,
  QuestionDetailVO,
  QuizEvaluationVO,
} from '@/types'
import monaco from '@/monaco'

const props = defineProps<{ id: string }>()
const router = useRouter()
const questionId = Number(props.id)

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

/* ---------------- 算法题 ---------------- */
const LANGS = [
  { value: 'java', label: 'Java' },
  { value: 'python3', label: 'Python 3' },
  { value: 'javascript', label: 'JavaScript' },
]
const MONACO_LANG: Record<string, string> = { java: 'java', python3: 'python', javascript: 'javascript' }
const language = ref('java')
const code = ref('')
const editorEl = ref<HTMLDivElement>()
let editor: import('monaco-editor').editor.IStandaloneCodeEditor | null = null
const judgeSubmitting = ref(false)
const judgeResult = ref<JudgeResultVO | null>(null)
let judgeTimer: ReturnType<typeof setTimeout> | null = null

const isChoice = computed(() => q.value?.type === 1)
const isEssay = computed(() => q.value?.type === 2)
const isCoding = computed(() => q.value?.type === 3)

async function load() {
  loading.value = true
  try {
    q.value = await questionApi.detail(questionId)
    startAt.value = Date.now()
    objectiveResult.value = null
    evaluation.value = null
    judgeResult.value = null
    optionKey.value = ''
    answer.value = ''
    if (q.value.type === 3) {
      if (q.value.language && LANGS.some((l) => l.value === q.value!.language)) {
        language.value = q.value.language
      }
      await nextTick()
      if (editorEl.value && !editor) {
        editor = monaco.editor.create(editorEl.value, {
          value: starterFor(language.value),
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
      }
    }
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

/* 下一题：随机抽同类型一题跳转 */
async function nextQuestion() {
  try {
    const resp = await fetch(`/api/questions/random?type=${q.value!.type}&count=1`, {
      headers: { Authorization: `Bearer ${localStorage.getItem('cs_token') || ''}` },
    })
    const body = await resp.json()
    const first = body?.data?.[0]
    if (first?.questionId) {
      router.replace(`/practice/${first.questionId}`)
      return
    }
    ElMessage.warning('暂时没有更多同类型题目')
  } catch {
    /* 忽略，留在当前题 */
  }
}

/* ---------------- 提交：选择题 ---------------- */
async function submitObjective() {
  if (!optionKey.value) {
    ElMessage.warning('请先选择一个选项')
    return
  }
  submitting.value = true
  try {
    objectiveResult.value = await quizApi.submitObjective({
      questionId,
      optionKey: optionKey.value,
      durationMs: Date.now() - startAt.value,
    })
  } catch {
    /* 拦截器已提示 */
  } finally {
    submitting.value = false
  }
}

/* ---------------- 提交：简答题（轮询 AI 评分） ---------------- */
async function submitEssay() {
  if (!answer.value.trim()) {
    ElMessage.warning('请先作答')
    return
  }
  evaluating.value = true
  evaluation.value = null
  try {
    const vo = await quizApi.submitEssay({
      questionId,
      answer: answer.value,
      durationMs: Date.now() - startAt.value,
    })
    pollEvaluation(vo.evaluationId, 0)
  } catch {
    evaluating.value = false
  }
}

function pollEvaluation(evalId: number, round: number) {
  if (round > 90) {
    evaluating.value = false
    ElMessage.error('评分超时，请稍后在刷题记录中查看')
    return
  }
  evalTimer = setTimeout(async () => {
    try {
      const vo = await quizApi.evaluation(evalId)
      if (vo.status === 'DONE' || vo.status === 'FAILED') {
        evaluation.value = vo
        evaluating.value = false
        if (vo.status === 'FAILED') ElMessage.error(vo.error || 'AI 评分失败')
        return
      }
      pollEvaluation(evalId, round + 1)
    } catch {
      evaluating.value = false
    }
  }, 2000)
}

/* ---------------- 提交：算法题（轮询判题） ---------------- */
function submitCode() {
  if (!code.value.trim()) {
    ElMessage.warning('请先编写代码')
    return
  }
  judgeSubmitting.value = true
  judgeResult.value = null
  judgeApi
    .submit({ questionId, language: language.value, code: code.value })
    .then((vo) => pollJudge(vo.submissionNo, 0))
    .catch(() => (judgeSubmitting.value = false))
}

function pollJudge(submissionNo: string, round: number) {
  if (round > 60) {
    judgeSubmitting.value = false
    ElMessage.error('判题超时')
    return
  }
  judgeTimer = setTimeout(async () => {
    try {
      const vo = await judgeApi.get(submissionNo)
      if (vo.status === 'FINISHED' || vo.status === 'FAILED') {
        judgeResult.value = vo
        judgeSubmitting.value = false
        return
      }
      pollJudge(submissionNo, round + 1)
    } catch {
      judgeSubmitting.value = false
    }
  }, 2000)
}

function onLangChange() {
  if (editor?.getModel()) monaco.editor.setModelLanguage(editor.getModel()!, MONACO_LANG[language.value] || 'java')
  // 切语言重置为对应 starter（LeetCode 同行为）；setValue 触发 onDidChangeModelContent 自动同步 code
  editor?.setValue(starterFor(language.value))
}

/** 当前语言的 LeetCode 风格默认骨架（无元数据时为空串） */
function starterFor(lang: string): string {
  return q.value?.codeMetas?.[lang]?.starterCode ?? ''
}

const JUDGE_RESULT_TAG: Record<string, string> = {
  AC: 'success',
  WA: 'warning',
  TLE: 'warning',
  MLE: 'warning',
  CE: 'info',
  RE: 'danger',
  SE: 'danger',
}

onMounted(load)
onBeforeUnmount(() => {
  if (evalTimer) clearTimeout(evalTimer)
  if (judgeTimer) clearTimeout(judgeTimer)
  editor?.dispose()
  editor = null
})
</script>

<template>
  <div class="page" v-loading="loading">
    <template v-if="q">
      <!-- 顶部工具条 -->
      <div class="topbar">
        <button class="back" title="返回题库" @click="router.push('/practice')">←</button>
        <span class="crumb">刷题 / {{ TYPE_LABEL[q.type] }}</span>
        <el-button class="next-btn" plain @click="nextQuestion">随机下一题 →</el-button>
      </div>

      <!-- 双栏工作台：左题述 · 右作答 -->
      <div class="workbench">
        <aside class="card desc-panel">
          <div class="head-tags">
            <span class="type-chip" :data-t="q.type">{{ TYPE_LABEL[q.type] }}</span>
            <span class="diff-chip" :data-d="q.difficulty">{{ DIFF_LABEL[q.difficulty] }}</span>
            <span v-for="kp in q.kpNames || []" :key="kp" class="kp">{{ kp }}</span>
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
                <el-button type="primary" @click="nextQuestion">下一题 →</el-button>
              </div>
            </div>
          </template>

          <!-- 简答题 -->
          <template v-else-if="isEssay">
            <div class="card block">
              <div class="work-label">作答区</div>
              <el-input
                v-model="answer"
                type="textarea"
                :rows="12"
                placeholder="写下你的答案，AI 将从要点覆盖、深度、准确性多维度评分"
                :disabled="evaluating"
              />
              <div class="actions">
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
                <div class="actions"><el-button type="primary" @click="nextQuestion">下一题 →</el-button></div>
              </template>
              <el-empty v-else :description="evaluation.error || '评分失败'" />
            </div>
          </template>

          <!-- 算法题 -->
          <template v-else>
            <div class="editor-toolbar card">
              <el-select v-model="language" style="width: 150px" @change="onLangChange">
                <el-option v-for="l in LANGS" :key="l.value" :value="l.value" :label="l.label" />
              </el-select>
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
              <div class="actions"><el-button type="primary" @click="nextQuestion">换一题 →</el-button></div>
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
  max-width: 1320px;
  margin: 0 auto;
  padding: 22px 24px 40px;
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
  align-items: start;
}
.desc-panel {
  position: sticky;
  top: 20px;
  max-height: calc(100vh - 64px);
  overflow-y: auto;
}
.work-col {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}
.work-label {
  font-size: 12px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.08em;
  color: var(--ci-text-3);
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
  font-size: 14px;
  line-height: 1.6;
  color: var(--ci-text-2);
  white-space: normal;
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
  .workbench {
    grid-template-columns: 1fr;
  }
  .desc-panel {
    position: static;
    max-height: none;
  }
}
</style>
