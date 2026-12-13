<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter, type LocationQuery } from 'vue-router'
import { quizApi } from '@/api'
import type { PageResult, QuizEvaluationVO, QuizRecordVO, QuizStatsVO, TagType } from '@/types'

const route = useRoute()
const router = useRouter()

const TYPE_LABEL: Record<number, string> = { 1: '选择', 2: '简答', 3: '算法' }
const TYPE_TAG: Record<number, TagType> = { 1: 'primary', 2: 'success', 3: 'warning' }
const VERDICT_LABEL: Record<string, string> = { correct: '优秀', partial: '部分命中', wrong: '未掌握' }
const DAY_OPTIONS = [7, 30, 90]
const DEFAULT_DAYS = 30
const PAGE_SIZE = 12

const stats = ref<QuizStatsVO | null>(null)
const statsLoading = ref(false)
const days = ref(DEFAULT_DAYS)
const list = ref<PageResult<QuizRecordVO>>({ total: 0, records: [] })
const loading = ref(false)
const pageNum = ref(1)
const filterType = ref<number | undefined>()
const range = ref<string[] | null>(null)

/* ---------------- 数据加载 ---------------- */
async function loadRecords() {
  loading.value = true
  try {
    list.value = await quizApi.records({
      pageNum: pageNum.value,
      pageSize: PAGE_SIZE,
      type: filterType.value || undefined,
      start: range.value?.[0],
      end: range.value?.[1],
    })
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

async function loadStats() {
  statsLoading.value = true
  try {
    stats.value = await quizApi.stats(days.value)
  } catch {
    /* 拦截器已提示 */
  } finally {
    statsLoading.value = false
  }
}

/* ---------------- URL 同步（筛选/分页可回退保留） ---------------- */
function str(v: unknown): string {
  return typeof v === 'string' ? v : ''
}

function num(v: unknown): number | undefined {
  if (typeof v !== 'string' || v === '') return undefined
  const n = Number(v)
  return Number.isFinite(n) ? n : undefined
}

function applyRouteQuery() {
  const q = route.query
  filterType.value = num(q.type)
  const start = str(q.start)
  const end = str(q.end)
  range.value = start && end ? [start, end] : null
  pageNum.value = Math.max(1, num(q.page) ?? 1)
  const d = num(q.days) ?? DEFAULT_DAYS
  days.value = DAY_OPTIONS.includes(d) ? d : DEFAULT_DAYS
}

/** 当前筛选状态指纹，用于避免 router.replace 触发重复加载 */
function stateKey(): string {
  return JSON.stringify([
    filterType.value ?? null,
    range.value?.[0] ?? '',
    range.value?.[1] ?? '',
    pageNum.value,
    days.value,
  ])
}

function routeQueryKey(q: LocationQuery): string {
  const d = num(q.days)
  return JSON.stringify([
    num(q.type) ?? null,
    str(q.start),
    str(q.end),
    Math.max(1, num(q.page) ?? 1),
    d != null && DAY_OPTIONS.includes(d) ? d : DEFAULT_DAYS,
  ])
}

let lastQueryKey = ''

function syncUrl() {
  lastQueryKey = stateKey()
  const q: Record<string, string> = {}
  if (filterType.value) q.type = String(filterType.value)
  if (range.value?.[0] && range.value[1]) {
    q.start = range.value[0]
    q.end = range.value[1]
  }
  if (pageNum.value > 1) q.page = String(pageNum.value)
  if (days.value !== DEFAULT_DAYS) q.days = String(days.value)
  router.replace({ path: '/records', query: q })
}

// 同组件内 query 变化（站内深链/浏览器前进后退）时重新应用并加载
watch(
  () => route.query,
  (q) => {
    const key = routeQueryKey(q)
    if (key === lastQueryKey) return
    lastQueryKey = key
    applyRouteQuery()
    void Promise.all([loadRecords(), loadStats()])
  },
)

function search() {
  pageNum.value = 1
  syncUrl()
  loadRecords()
}

function resetFilters() {
  filterType.value = undefined
  range.value = null
  search()
}

function setDays(d: number) {
  if (days.value === d) return
  days.value = d
  syncUrl()
  loadStats()
}

function goPage(p: number) {
  pageNum.value = p
  syncUrl()
  loadRecords()
}

/* ---------------- 概览 ---------------- */
const totalQuestions = computed(() => stats.value?.totalQuestions ?? 0)
const activeDays = computed(() => stats.value?.totalDays ?? 0)
const windowCount = computed(() => (stats.value?.daily || []).reduce((s, d) => s + d.count, 0))

function fmtRate(v: number | null | undefined) {
  return v == null ? '-' : `${Math.round(v * 100)}%`
}

/* 补齐没有刷题的日期，保证柱状图连续 */
const dailySeries = computed(() => {
  const map = new Map((stats.value?.daily || []).map((d) => [d.date, d]))
  const today = new Date()
  const out: { date: string; short: string; count: number; correctRate: number | null }[] = []
  for (let i = days.value - 1; i >= 0; i--) {
    const dt = new Date(today.getFullYear(), today.getMonth(), today.getDate() - i)
    const key = `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}-${String(dt.getDate()).padStart(2, '0')}`
    const item = map.get(key)
    out.push({
      date: key,
      short: key.slice(5),
      count: item?.count ?? 0,
      correctRate: item?.correctRate ?? null,
    })
  }
  return out
})

const maxDaily = computed(() => Math.max(1, ...dailySeries.value.map((d) => d.count)))

function barHeight(count: number) {
  if (!count) return '2px'
  return `${Math.max(8, Math.round((count / maxDaily.value) * 100))}%`
}

function barColor(rate: number | null) {
  if (rate == null) return 'rgba(148, 163, 184, 0.45)'
  if (rate >= 0.8) return 'var(--ci-primary)'
  if (rate >= 0.5) return '#e6a23c'
  return 'var(--ci-danger)'
}

function barTitle(d: { date: string; count: number; correctRate: number | null }) {
  if (!d.count) return `${d.date}：未刷题`
  return `${d.date}：${d.count} 题，正确率 ${fmtRate(d.correctRate)}`
}

/* 只显示首尾与间隔标签，避免 30/90 天过密 */
function showTrendLabel(index: number) {
  const step = days.value <= 7 ? 1 : days.value <= 30 ? 5 : 15
  return index === dailySeries.value.length - 1 || index % step === 0
}

/* ---------------- 知识点热力 ---------------- */
const kpHeat = computed(() => (stats.value?.kpHeat || []).slice(0, 20))
const maxKpCount = computed(() => Math.max(1, ...kpHeat.value.map((k) => k.count)))

function heatStyle(item: { count: number; correctRate: number | null }) {
  if (item.correctRate == null) {
    return {
      background: 'rgba(148, 163, 184, 0.1)',
      borderColor: 'rgba(148, 163, 184, 0.22)',
    }
  }
  // 正确率 0 → 红(4)，1 → 绿(122)；题量越大底色越深
  const hue = Math.round(4 + item.correctRate * 118)
  const alpha = 0.1 + (item.count / maxKpCount.value) * 0.22
  return {
    background: `hsla(${hue}, 72%, 42%, ${alpha.toFixed(2)})`,
    borderColor: `hsla(${hue}, 72%, 42%, 0.42)`,
  }
}

function openKp(item: { kpId: number; kpName: string }) {
  router.push({
    path: '/practice',
    query: { tab: 'bank', kpId: String(item.kpId), kpName: item.kpName },
  })
}

/* ---------------- 记录操作 ---------------- */
function fmtTime(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

function fmtDuration(ms: number | null) {
  if (ms == null) return '-'
  const s = ms / 1000
  if (s < 60) return `${s.toFixed(s < 10 ? 1 : 0)}s`
  return `${Math.floor(s / 60)}m${Math.round(s % 60)}s`
}

function answerPreview(row: QuizRecordVO) {
  const text = (row.answerContent || '').trim()
  if (!text) return '-'
  if (row.type === 1) return `选项 ${text}`
  return text.length > 80 ? `${text.slice(0, 80)}…` : text
}

function openQuestion(row: QuizRecordVO) {
  router.push(`/practice/${row.questionId}`)
}

/** 简答评分 ID 即记录 ID；老接口未返回 evaluationId 时兜底 */
function evalIdOf(row: QuizRecordVO): number | null {
  return row.evaluationId ?? (row.type === 2 ? row.id : null)
}

function canViewEvaluation(row: QuizRecordVO) {
  return row.type === 2 && evalIdOf(row) != null
}

/* ---------------- 评分详情（含离开页面后的补看） ---------------- */
const evalVisible = ref(false)
const evalRecord = ref<QuizRecordVO | null>(null)
const evalData = ref<QuizEvaluationVO | null>(null)
const evalError = ref('')
const evalLoading = ref(false)
let evalTimer: ReturnType<typeof setTimeout> | null = null
let evalSeq = 0

function stopEvalPolling() {
  if (evalTimer) clearTimeout(evalTimer)
  evalTimer = null
}

function verdictTag(verdict: string | null): TagType {
  if (verdict === 'correct') return 'success'
  if (verdict === 'partial') return 'warning'
  if (verdict === 'wrong') return 'danger'
  return 'info'
}

function syncRecordFromEvaluation(id: number, vo: QuizEvaluationVO) {
  const idx = list.value.records.findIndex((r) => evalIdOf(r) === id)
  if (idx < 0 || vo.score == null) return
  const row = list.value.records[idx]
  list.value.records[idx] = { ...row, score: vo.score, isCorrect: vo.score >= 50 }
}

async function fetchEvaluation(id: number, seq: number, round: number) {
  if (seq !== evalSeq) return
  try {
    const vo = await quizApi.evaluation(id)
    if (seq !== evalSeq) return
    evalData.value = vo
    if (vo.status === 'PENDING') {
      if (round < 90) {
        evalTimer = setTimeout(() => void fetchEvaluation(id, seq, round + 1), 2000)
      } else {
        evalError.value = '评分仍在生成中，请稍后重新打开查看'
      }
      return
    }
    syncRecordFromEvaluation(id, vo)
    if (vo.status === 'DONE') void loadStats()
  } catch (e) {
    if (seq !== evalSeq) return
    evalError.value = e instanceof Error && e.message ? e.message : '评分详情加载失败'
  } finally {
    if (seq === evalSeq) evalLoading.value = false
  }
}

async function openEvaluation(row: QuizRecordVO) {
  const id = evalIdOf(row)
  if (id == null) return
  evalRecord.value = row
  evalData.value = null
  evalError.value = ''
  evalVisible.value = true
  evalLoading.value = true
  stopEvalPolling()
  const seq = ++evalSeq
  await fetchEvaluation(id, seq, 0)
}

watch(evalVisible, (visible) => {
  if (visible) return
  evalSeq += 1
  stopEvalPolling()
})

onBeforeUnmount(() => {
  evalSeq += 1
  stopEvalPolling()
})

onMounted(() => {
  applyRouteQuery()
  lastQueryKey = routeQueryKey(route.query)
  void Promise.all([loadRecords(), loadStats()])
})
</script>

<template>
  <div class="page">
    <div class="page-hero">
      <div>
        <h1 class="page-title">刷题记录</h1>
        <p class="page-desc">每一次作答都有迹可循：选择题判分、简答 AI 评分与知识点掌握度</p>
      </div>
      <el-button type="primary" plain @click="router.push('/practice')">去刷题</el-button>
    </div>

    <!-- 概览 -->
    <div class="stat-grid" v-loading="statsLoading">
      <div class="stat-card">
        <div class="stat-label">累计刷题</div>
        <div class="stat-value">{{ totalQuestions }}<span class="unit">题</span></div>
      </div>
      <div class="stat-card">
        <div class="stat-label">总正确率</div>
        <div class="stat-value">{{ fmtRate(stats?.correctRate) }}</div>
      </div>
      <div class="stat-card">
        <div class="stat-label">活跃天数</div>
        <div class="stat-value">{{ activeDays }}<span class="unit">天</span></div>
      </div>
      <div class="stat-card">
        <div class="stat-label">近 {{ days }} 天题量</div>
        <div class="stat-value">{{ windowCount }}<span class="unit">题</span></div>
      </div>
    </div>

    <!-- 趋势 + 知识点热力 -->
    <div class="panel-grid">
      <section class="card trend-card">
        <div class="card-head">
          <h2>每日刷题</h2>
          <div class="seg-switch small">
            <button
              v-for="d in DAY_OPTIONS"
              :key="d"
              class="seg"
              :class="{ on: days === d }"
              @click="setDays(d)"
            >
              近{{ d }}天
            </button>
          </div>
        </div>
        <div v-if="windowCount > 0" class="trend">
          <div v-for="(d, i) in dailySeries" :key="d.date" class="trend-col" :title="barTitle(d)">
            <div class="trend-bar-wrap">
              <div class="trend-bar" :style="{ height: barHeight(d.count), background: barColor(d.correctRate) }" />
            </div>
            <span class="trend-label" :class="{ hidden: !showTrendLabel(i) }">{{ d.short }}</span>
          </div>
        </div>
        <el-empty v-else description="最近还没有刷题记录" :image-size="70" />
      </section>

      <section class="card heat-card">
        <div class="card-head">
          <h2>知识点掌握</h2>
          <span class="card-hint">越绿正确率越高 · 点击去刷题</span>
        </div>
        <div v-if="kpHeat.length" class="heat-grid">
          <button
            v-for="k in kpHeat"
            :key="k.kpId"
            class="heat-tile"
            :style="heatStyle(k)"
            :title="`${k.kpName}：${k.count} 题，正确率 ${fmtRate(k.correctRate)}`"
            @click="openKp(k)"
          >
            <span class="heat-name">{{ k.kpName }}</span>
            <span class="heat-meta">{{ k.count }}题 · {{ fmtRate(k.correctRate) }}</span>
          </button>
        </div>
        <el-empty v-else description="作答后自动生成知识点热力" :image-size="70" />
      </section>
    </div>

    <!-- 作答记录 -->
    <section class="card table-card">
      <div class="card-head">
        <h2>作答记录</h2>
        <div class="filters">
          <el-select
            v-model="filterType"
            placeholder="全部题型"
            clearable
            size="large"
            style="width: 130px"
            @change="search"
          >
            <el-option label="选择题" :value="1" />
            <el-option label="简答题" :value="2" />
            <el-option label="算法题" :value="3" />
          </el-select>
          <el-date-picker
            v-model="range"
            type="daterange"
            value-format="YYYY-MM-DD"
            start-placeholder="开始日期"
            end-placeholder="结束日期"
            size="large"
            style="width: 260px"
            @change="search"
          />
          <el-button plain size="large" @click="resetFilters">重置</el-button>
        </div>
      </div>

      <el-table :data="list.records" v-loading="loading" data-testid="quiz-record-table">
        <el-table-column label="题目" min-width="260">
          <template #default="{ row }">
            <button class="title-link" @click="openQuestion(row as QuizRecordVO)">
              {{ row.questionTitle }}
            </button>
          </template>
        </el-table-column>
        <el-table-column label="题型" width="90">
          <template #default="{ row }">
            <el-tag :type="TYPE_TAG[row.type] || 'info'" size="small" effect="plain">
              {{ TYPE_LABEL[row.type] || '未知' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="作答" min-width="220">
          <template #default="{ row }">
            <span class="answer" :title="row.answerContent || ''">{{ answerPreview(row as QuizRecordVO) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="结果" width="100">
          <template #default="{ row }">
            <el-tag v-if="row.isCorrect === true" type="success" size="small" effect="plain">正确</el-tag>
            <el-tag v-else-if="row.isCorrect === false" type="danger" size="small" effect="plain">错误</el-tag>
            <el-tag v-else type="info" size="small" effect="plain">
              {{ row.type === 2 ? '待评分' : '未判定' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="AI 评分" width="90" align="center">
          <template #default="{ row }">
            <span v-if="row.score != null" class="score">{{ row.score }}</span>
            <span v-else class="muted">-</span>
          </template>
        </el-table-column>
        <el-table-column label="用时" width="90" align="center">
          <template #default="{ row }">
            <span class="muted">{{ fmtDuration(row.durationMs) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="160">
          <template #default="{ row }">
            <span class="muted">{{ fmtTime(row.createdAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button
              v-if="canViewEvaluation(row as QuizRecordVO)"
              size="small"
              type="primary"
              link
              @click="openEvaluation(row as QuizRecordVO)"
              >评分详情</el-button
            >
            <el-button v-else size="small" link @click="openQuestion(row as QuizRecordVO)">去重做</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty
            :description="
              filterType === 3
                ? '算法判题记录暂未纳入刷题记录，可在题库中练习'
                : '还没有刷题记录，去题库练一题吧'
            "
            :image-size="90"
          >
            <el-button type="primary" @click="router.push('/practice')">去刷题</el-button>
          </el-empty>
        </template>
      </el-table>

      <div v-if="list.total > PAGE_SIZE" class="pager">
        <el-pagination
          background
          layout="prev, pager, next"
          :total="list.total"
          :page-size="PAGE_SIZE"
          :current-page="pageNum"
          @current-change="goPage"
        />
      </div>
    </section>

    <!-- 简答评分详情 -->
    <el-dialog
      v-model="evalVisible"
      title="简答评分详情"
      width="640px"
      :close-on-click-modal="false"
      data-testid="quiz-eval-dialog"
    >
      <div v-loading="evalLoading" class="eval-body">
        <div class="eval-question">
          <b>{{ evalRecord?.questionTitle }}</b>
          <p class="eval-answer">{{ evalRecord?.answerContent || '（无作答内容）' }}</p>
        </div>

        <el-alert v-if="evalError" type="error" :closable="false" :title="evalError" />
        <template v-else-if="evalData">
          <div v-if="evalData.status === 'PENDING'" class="eval-pending">
            <span class="spinner" />
            评分生成中，页面会自动刷新…
          </div>
          <el-alert
            v-else-if="evalData.status === 'FAILED'"
            type="error"
            :closable="false"
            title="AI 评分失败"
            :description="evalData.error || '评分服务暂不可用，请稍后重试'"
          />
          <template v-else>
            <div class="eval-score-row">
              <div class="eval-score">
                <span class="eval-score-num">{{ evalData.score }}</span>
                <span class="eval-score-unit">分</span>
              </div>
              <el-tag size="large" effect="dark" :type="verdictTag(evalData.verdict)">
                {{ VERDICT_LABEL[evalData.verdict || ''] || evalData.verdict }}
              </el-tag>
            </div>

            <div v-if="evalData.keyPointsHit?.length" class="eval-sec">
              <b>命中要点</b>
              <div class="tags">
                <span v-for="k in evalData.keyPointsHit" :key="k" class="kp good">{{ k }}</span>
              </div>
            </div>
            <div v-if="evalData.keyPointsMissed?.length" class="eval-sec">
              <b>遗漏要点</b>
              <div class="tags">
                <span v-for="k in evalData.keyPointsMissed" :key="k" class="kp bad">{{ k }}</span>
              </div>
            </div>
            <div v-if="evalData.errorTags?.length" class="eval-sec">
              <b>弱点标签</b>
              <div class="tags">
                <span v-for="k in evalData.errorTags" :key="k" class="kp warn">{{ k }}</span>
              </div>
            </div>
            <div v-if="evalData.suggestion" class="eval-sec">
              <b>改进建议</b>
              <p class="eval-suggestion">{{ evalData.suggestion }}</p>
            </div>
          </template>
        </template>
        <el-empty v-else-if="!evalLoading" description="暂无评分详情" :image-size="70" />
      </div>
      <template #footer>
        <el-button @click="evalVisible = false">关闭</el-button>
        <el-button v-if="evalRecord" type="primary" @click="openQuestion(evalRecord)">去重做</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  max-width: var(--ci-page-max);
  margin: 0 auto;
  padding: 22px 24px 40px;
  box-sizing: border-box;
}

/* ---------- 页头 ---------- */
.page-hero {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 18px;
}
.page-title {
  margin: 0;
  font-size: 24px;
  font-weight: 800;
  letter-spacing: -0.01em;
  color: var(--ci-text);
}
.page-desc {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--ci-text-3);
}

/* ---------- 概览 ---------- */
.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 14px;
}
.stat-card {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 16px 18px;
}
.stat-label {
  font-size: 12.5px;
  color: var(--ci-text-3);
}
.stat-value {
  margin-top: 8px;
  font-size: 28px;
  font-weight: 800;
  line-height: 1.1;
  color: var(--ci-text);
}
.stat-value .unit {
  margin-left: 4px;
  font-size: 13px;
  font-weight: 500;
  color: var(--ci-text-3);
}

/* ---------- 卡片 ---------- */
.card {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 18px 20px;
  box-sizing: border-box;
}
.panel-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 14px;
  margin-bottom: 14px;
}
.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
}
.card-head h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ci-text);
}
.card-hint {
  font-size: 12px;
  color: var(--ci-text-3);
}

/* ---------- 每日趋势 ---------- */
.seg-switch.small {
  display: flex;
  gap: 4px;
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  border-radius: 10px;
  padding: 3px;
}
.seg-switch.small .seg {
  border: none;
  background: transparent;
  color: var(--ci-text-3);
  font-size: 12px;
  padding: 4px 10px;
  border-radius: 7px;
  cursor: pointer;
  transition: all 0.18s ease;
}
.seg-switch.small .seg.on {
  background: var(--ci-surface);
  color: var(--ci-primary-strong);
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(20, 40, 30, 0.08);
}
.trend {
  display: flex;
  align-items: flex-end;
  gap: 4px;
  height: 170px;
}
.trend-col {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  height: 100%;
}
.trend-bar-wrap {
  flex: 1;
  width: 100%;
  display: flex;
  align-items: flex-end;
  justify-content: center;
}
.trend-bar {
  width: 62%;
  max-width: 18px;
  border-radius: 4px 4px 2px 2px;
  transition: height 0.25s ease;
}
.trend-label {
  margin-top: 6px;
  font-size: 10.5px;
  color: var(--ci-text-3);
  white-space: nowrap;
  transform: rotate(-30deg);
  transform-origin: center;
  height: 18px;
}
.trend-label.hidden {
  visibility: hidden;
}

/* ---------- 知识点热力 ---------- */
.heat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(128px, 1fr));
  gap: 8px;
}
.heat-tile {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 4px;
  padding: 10px 12px;
  border-radius: var(--ci-radius-sm);
  border: 1px solid transparent;
  cursor: pointer;
  text-align: left;
  transition: transform 0.16s ease, box-shadow 0.16s ease;
}
.heat-tile:hover {
  transform: translateY(-1px);
  box-shadow: 0 4px 12px rgba(20, 40, 30, 0.1);
}
.heat-name {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ci-text);
}
.heat-meta {
  font-size: 11px;
  color: var(--ci-text-2);
}

/* ---------- 记录表 ---------- */
.table-card {
  padding-bottom: 14px;
}
.filters {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.title-link {
  border: none;
  background: transparent;
  padding: 0;
  font: inherit;
  font-size: 13.5px;
  color: var(--ci-text);
  cursor: pointer;
  text-align: left;
  transition: color 0.16s ease;
}
.title-link:hover {
  color: var(--ci-primary-strong);
}
.answer {
  display: block;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12.5px;
  color: var(--ci-text-2);
}
.score {
  font-weight: 700;
  color: var(--ci-primary-strong);
}
.muted {
  font-size: 12.5px;
  color: var(--ci-text-3);
}
.pager {
  display: flex;
  justify-content: flex-end;
  margin-top: 14px;
}

/* ---------- 评分详情 ---------- */
.eval-body {
  min-height: 140px;
}
.eval-question {
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  padding: 12px 14px;
  margin-bottom: 14px;
}
.eval-question b {
  font-size: 13.5px;
  color: var(--ci-text);
}
.eval-answer {
  margin: 8px 0 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--ci-text-2);
  white-space: pre-wrap;
  max-height: 130px;
  overflow-y: auto;
}
.eval-pending {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 22px 4px;
  font-size: 13.5px;
  color: var(--ci-text-2);
}
.spinner {
  width: 16px;
  height: 16px;
  border: 2px solid rgba(0, 168, 112, 0.2);
  border-top-color: var(--ci-primary);
  border-radius: 50%;
  animation: spin 0.8s linear infinite;
  flex-shrink: 0;
}
@keyframes spin {
  to {
    transform: rotate(360deg);
  }
}
.eval-score-row {
  display: flex;
  align-items: center;
  gap: 16px;
  margin-bottom: 16px;
}
.eval-score {
  display: flex;
  align-items: baseline;
  gap: 3px;
  padding: 8px 18px;
  border-radius: var(--ci-radius-sm);
  background: var(--ci-primary-soft);
  border: 1px solid rgba(0, 168, 112, 0.28);
}
.eval-score-num {
  font-size: 32px;
  font-weight: 800;
  line-height: 1;
  background: var(--ci-gradient);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}
.eval-score-unit {
  font-size: 13px;
  color: var(--ci-text-3);
}
.eval-sec {
  margin: 14px 0;
}
.eval-sec b {
  display: block;
  margin-bottom: 8px;
  font-size: 13px;
  color: var(--ci-text);
}
.tags {
  display: flex;
  flex-wrap: wrap;
  gap: 7px;
}
.kp {
  padding: 3px 12px;
  border-radius: 999px;
  font-size: 12.5px;
}
.kp.good {
  color: var(--ci-success);
  background: rgba(22, 163, 74, 0.08);
  border: 1px solid rgba(22, 163, 74, 0.22);
}
.kp.bad {
  color: var(--ci-danger);
  background: rgba(229, 72, 77, 0.07);
  border: 1px solid rgba(229, 72, 77, 0.2);
}
.kp.warn {
  color: var(--ci-warning);
  background: rgba(217, 119, 6, 0.08);
  border: 1px solid rgba(217, 119, 6, 0.22);
}
.eval-suggestion {
  margin: 0;
  padding: 12px 14px;
  border-radius: var(--ci-radius-sm);
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  font-size: 13px;
  line-height: 1.75;
  color: var(--ci-text-2);
  white-space: pre-wrap;
}

@media (max-width: 980px) {
  .stat-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .panel-grid {
    grid-template-columns: 1fr;
  }
  .card-head {
    align-items: flex-start;
    flex-direction: column;
  }
  .filters {
    width: 100%;
  }
}
</style>
