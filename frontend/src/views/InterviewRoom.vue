<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { interviewApi } from '@/api'
import { connectSse, type SseConnection } from '@/sse'
import type { CodingInterrupt, InterviewDetailVO, InterviewReportVO, JudgeUpdate, MessageVO } from '@/types'
import ReportDialog from '@/components/ReportDialog.vue'
import monaco from '@/monaco'

const props = defineProps<{ id: string }>()
const sessionId = Number(props.id)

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

const inputText = ref('')
const sending = ref(false)

/** 算法题中断态（interrupt 事件） */
const coding = ref<CodingInterrupt | null>(null)
const code = ref('')
const language = ref('java')
const submittingCode = ref(false)
/** 判题进度（judge_update 事件，M8）：PENDING 判题中 → FINISHED 出结果 */
const judgeUpdate = ref<JudgeUpdate | null>(null)

/** 报告 */
const reportVisible = ref(false)
const report = ref<InterviewReportVO | null>(null)
let reportTimer: ReturnType<typeof setInterval> | null = null

let sse: SseConnection | null = null
let reconnectTimer: ReturnType<typeof setTimeout> | null = null
/** SSE 错误已提示过（重连期间去重，恢复后重置） */
const sseErrorShown = ref(false)
const listEl = ref<HTMLDivElement>()

/* ---------------- Monaco（interrupt 到达时挂载） ---------------- */
const editorEl = ref<HTMLDivElement>()
let editor: import('monaco-editor').editor.IStandaloneCodeEditor | null = null
const LANG_MAP: Record<string, string> = { java: 'java', python3: 'python', javascript: 'javascript' }

function editorLang(): string {
  return LANG_MAP[language.value] || 'java'
}

watch(coding, async (val) => {
  if (!val) return
  await nextTick()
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
  }
  editor.setValue('')
  monaco.editor.setModelLanguage(editor.getModel()!, editorLang())
})

watch(language, () => {
  if (editor?.getModel()) monaco.editor.setModelLanguage(editor.getModel()!, editorLang())
})

/* ---------------- SSE ---------------- */
function handleStageEvent(data: any) {
  // 重连成功（服务端回放 stage），清除错误提示
  if (sseErrorShown.value) {
    sseErrorShown.value = false
    errorTip.value = ''
  }
  if (data?.stage) stage.value = { name: data.stage, index: data.index ?? 0, total: data.total ?? 0 }
}

function handleMessageDone() {
  if (streamingText.value) {
    messages.value.push({
      messageId: Date.now(),
      role: 0,
      stage: stage.value.name,
      content: streamingText.value,
      meta: null,
      createdAt: new Date().toISOString(),
    })
    streamingText.value = ''
  }
  aiBusy.value = false
  scrollBottom()
}

function handleFinal() {
  finished.value = true
  aiBusy.value = false
  coding.value = null
  openReport()
}

function handleSseError(data: any) {
  // 连续失败只提示一次，避免重连期间错误弹窗刷屏
  if (!sseErrorShown.value) {
    sseErrorShown.value = true
    errorTip.value = data?.message || 'AI 服务暂时不可用'
    ElMessage.error(errorTip.value)
  }
  aiBusy.value = false
}

function connectStream() {
  sse?.abort()
  sse = connectSse(`/api/interviews/${sessionId}/stream`, {
    stage: handleStageEvent,
    token: (d: any) => {
      aiBusy.value = true
      streamingText.value += d?.content ?? ''
      scrollBottom()
    },
    message_done: handleMessageDone,
    interrupt: (d: CodingInterrupt) => {
      coding.value = d
      judgeUpdate.value = null
      language.value = d.languages?.[0] || 'java'
      ElMessage.info('进入算法手撕环节，完成编码后点击「提交运行」')
    },
    judge_update: (d: JudgeUpdate) => {
      judgeUpdate.value = d
      if (d.status === 'FINISHED' || d.status === 'FAILED') {
        const ok = d.result === 'AC'
        ElMessage({
          message: `判题完成：${d.result}（${d.passedCases ?? 0}/${d.totalCases ?? 0} 用例）`,
          type: ok ? 'success' : 'warning',
        })
      }
    },
    final: handleFinal,
    error: handleSseError,
  })
  // 服务端 complete 或网络断开：面试未结束则 3s 后自动重连（服务端按 /state 回放）
  sse.done.then(() => {
    if (!finished.value && !coding.value && !reconnectTimer) {
      reconnectTimer = setTimeout(() => {
        reconnectTimer = null
        if (!finished.value) connectStream()
      }, 3000)
    }
  })
}

/* ---------------- 操作 ---------------- */
const inputEnabled = computed(
  () => !!detail.value && detail.value.status !== 2 && !coding.value && !aiBusy.value && !finished.value,
)

async function send() {
  const content = inputText.value.trim()
  if (!content) return
  inputText.value = ''
  sending.value = true
  try {
    await interviewApi.sendMessage(sessionId, content)
    // 用户消息立即上屏（乐观更新；历史接口为准）
    messages.value.push({
      messageId: Date.now(),
      role: 1,
      stage: stage.value.name,
      content,
      meta: null,
      createdAt: new Date().toISOString(),
    })
    aiBusy.value = true
    scrollBottom()
  } catch {
    inputText.value = content
  } finally {
    sending.value = false
  }
}

async function submitCode(action: 'submit' | 'skip') {
  if (action === 'submit' && !code.value.trim()) {
    ElMessage.warning('请先编写代码')
    return
  }
  if (action === 'submit' && !coding.value?.questionId) {
    ElMessage.error('缺少题目信息，无法提交')
    return
  }
  submittingCode.value = true
  try {
    await interviewApi.codeSubmit(sessionId, {
      action,
      questionId: coding.value?.questionId ?? undefined,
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
      // 提交后进入异步判题：显示判题中状态，AI 点评由 judge_update 后推流
      judgeUpdate.value = {
        submissionNo: '',
        status: 'PENDING',
        message: '判题中…',
      }
    }
    coding.value = null
    aiBusy.value = true
    scrollBottom()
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
async function pollReport() {
  try {
    const vo = await interviewApi.report(sessionId)
    report.value = vo
    if (vo && vo.status !== 0) {
      if (reportTimer) clearInterval(reportTimer)
      reportTimer = null
    }
  } catch {
    /* 轮询失败静默，下轮重试 */
  }
}

function openReport() {
  reportVisible.value = true
  pollReport()
  if (!reportTimer) reportTimer = setInterval(pollReport, 3000)
}

/* ---------------- 辅助 ---------------- */
function scrollBottom() {
  nextTick(() => listEl.value?.scrollTo({ top: listEl.value.scrollHeight, behavior: 'smooth' }))
}

const stagePercent = computed(() => {
  if (!stage.value.total) return 0
  return Math.min(100, Math.round(((stage.value.index + 0.5) / stage.value.total) * 100))
})

const aiBubbleCount = computed(() => messages.value.filter((m) => m.role === 0).length)

/* ---------------- 生命周期 ---------------- */
onMounted(async () => {
  try {
    detail.value = await interviewApi.detail(sessionId)
  } catch {
    return
  }
  messages.value = detail.value.messages
  finished.value = detail.value.status === 2
  if (detail.value.currentStage) {
    stage.value = { name: detail.value.currentStage, index: 0, total: detail.value.questionCount }
  }
  // 断线重连：detail.messages 已回放历史；只补 stage 摘要与 interrupt 载荷（SSE 恢复流自带）
  if (!finished.value) {
    connectStream()
  } else if (detail.value.reportStatus !== null && detail.value.reportStatus !== undefined) {
    // 历史场次直接看报告
    openReport()
  }
})

onBeforeUnmount(() => {
  sse?.abort()
  editor?.dispose()
  editor = null
  if (reconnectTimer) clearTimeout(reconnectTimer)
  if (reportTimer) clearInterval(reportTimer)
})
</script>

<template>
  <div class="room" v-if="detail">
    <!-- 顶部：面试进度 -->
    <div class="progress-card">
      <div class="progress-head">
        <div class="progress-left">
          <button class="back" @click="$router.push('/')" title="返回面试列表">←</button>
          <b class="room-title">面试 #{{ detail.sessionId }}</b>
          <span class="stage-chip">
            <span class="stage-dot" :class="{ live: !finished }" />
            {{ finished ? '已结束' : STAGE_LABEL[stage.name] || stage.name }}
            <template v-if="stage.total && !finished">（{{ stage.index }}/{{ stage.total }}）</template>
          </span>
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
          <!-- 判题状态条（M8：提交后 PENDING → FINISHED） -->
          <div v-if="judgeUpdate" class="judge-bar" data-testid="judge-status">
            <template v-if="judgeUpdate.status === 'PENDING' || judgeUpdate.status === 'JUDGING'">
              <span class="judge-spinner" />
              <span>沙箱判题中…</span>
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
              :rows="2"
              resize="none"
              placeholder="输入回答，Ctrl + Enter 发送"
              :disabled="!inputEnabled"
              @keydown.ctrl.enter.prevent="send"
              data-testid="chat-input"
            />
            <div class="btns">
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

      <!-- 算法题侧栏（interrupt 到达时展开） -->
      <div v-if="coding" class="coding card" data-testid="coding-panel">
        <div class="coding-head">
          <b>{{ coding.title }}</b>
          <el-tag size="small" type="warning" effect="plain" round>
            {{ Math.round(coding.timeLimitMs / 1000) }}s / {{ Math.round(coding.memLimitKb / 1024) }}MB
          </el-tag>
        </div>
        <div class="coding-lang">
          <span class="lang-label">语言</span>
          <el-radio-group v-model="language" size="small">
            <el-radio-button v-for="l in coding.languages" :key="l" :value="l">{{ l }}</el-radio-button>
          </el-radio-group>
        </div>
        <div class="editor" ref="editorEl"></div>
        <div class="coding-btns">
          <el-button
            type="primary"
            :loading="submittingCode"
            data-testid="submit-code-btn"
            @click="submitCode('submit')"
            >提交运行</el-button
          >
          <el-button :disabled="submittingCode" @click="submitCode('skip')">跳过本题</el-button>
        </div>
      </div>
    </div>

    <ReportDialog v-model="reportVisible" :report="report" />
  </div>
  <div v-else class="loading" v-loading="true" element-loading-text="加载面试间…"></div>
</template>

<style scoped>
.room {
  max-width: 1320px;
  margin: 0 auto;
  padding: 20px 24px 24px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-height: calc(100vh - 60px);
  box-sizing: border-box;
}
.card {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 14px 18px;
}

/* ---------- 进度卡 ---------- */
.progress-card {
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
}
.chat {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.messages {
  flex: 1;
  overflow-y: auto;
  padding: 12px 6px;
  min-height: 340px;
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
  gap: 8px;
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

/* ---------- 算法侧栏 ---------- */
.coding {
  width: 46%;
  display: flex;
  flex-direction: column;
  min-width: 420px;
  background: var(--ci-bg-soft);
}
.coding-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  color: var(--ci-text);
}
.coding-lang {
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
.editor {
  flex: 1;
  height: 380px;
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  overflow: hidden;
}
.coding-btns {
  margin-top: 12px;
  display: flex;
  gap: 10px;
}
.loading {
  min-height: 300px;
}

@media (max-width: 1020px) {
  .main-area {
    flex-direction: column;
  }
  .coding {
    width: 100%;
    min-width: 0;
  }
  .stage-steps .step-name {
    display: none;
  }
}
</style>
