<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { interviewApi, resumeApi } from '@/api'
import { POSITION_LABEL, POSITION_OPTIONS } from '@/constants/position'
import { checkAiReady, ensureAiReady } from '@/utils/aiReady'
import { loadCharts, type EChartsInstance, type EChartsModule } from '@/utils/chartLoader'
import type { InterviewSessionVO, InterviewStatsVO, PageResult, ResumeVO, TagType } from '@/types'

const router = useRouter()
const route = useRoute()

const TYPE_LABEL: Record<string, string> = {
  technical: '技术综合面',
  bagu: '八股专项面',
  project: '项目深挖面',
  hr: 'HR 行为面',
}
const STATUS_LABEL: Record<number, string> = {
  0: '待开始',
  1: '进行中',
  2: '已结束',
  3: '中断可恢复',
}
const STATUS_TAG: Record<number, TagType> = { 0: 'danger', 1: 'success', 2: 'primary', 3: 'warning' }

const list = ref<PageResult<InterviewSessionVO>>({ total: 0, records: [] })
/** 全量统计（非当前页） */
const stats = ref<InterviewStatsVO | null>(null)
const statsLoading = ref(false)
const loading = ref(false)
const pageSize = 10

type ListFilter = 'all' | 'active' | 'created' | 'running' | 'interrupted' | 'finished'

const STATUS_TABS: { value: ListFilter; label: string }[] = [
  { value: 'all', label: '全部' },
  { value: 'active', label: '未完成' },
  { value: 'created', label: '待开始' },
  { value: 'running', label: '进行中' },
  { value: 'interrupted', label: '可恢复' },
  { value: 'finished', label: '已结束' },
]

const FILTER_VALUES: ListFilter[] = ['active', 'created', 'running', 'interrupted', 'finished']

function readPage(): number {
  const raw = route.query.page
  const n = typeof raw === 'string' ? Number(raw) : 1
  return Number.isFinite(n) && n >= 1 ? Math.floor(n) : 1
}

function readFilter(): ListFilter {
  const raw = route.query.filter
  return typeof raw === 'string' && (FILTER_VALUES as string[]).includes(raw)
    ? (raw as ListFilter)
    : 'all'
}

const pageNum = ref(readPage())
/** 统计卡点击筛选：全部 / 未完成（0,1,3）/ 已完成 */
const listFilter = ref<ListFilter>(readFilter())

function syncRoute() {
  const query: Record<string, string> = {}
  if (listFilter.value !== 'all') query.filter = listFilter.value
  if (pageNum.value > 1) query.page = String(pageNum.value)
  router.replace({ path: '/interviews', query })
}

// 浏览器前进/后退时同步页码与筛选
watch(
  () => route.query,
  () => {
    const p = readPage()
    const f = readFilter()
    if (p === pageNum.value && f === listFilter.value) return
    pageNum.value = p
    listFilter.value = f
    load()
  },
)

function changePage(p: number) {
  pageNum.value = p
  syncRoute()
  load()
}

function selectFilter(f: ListFilter) {
  if (listFilter.value === f) return
  listFilter.value = f
  pageNum.value = 1
  syncRoute()
  load()
}

const dialogVisible = ref(false)
const creating = ref(false)
/** 弹窗打开时预检 AI Key，提前提示而不是填完才拦 */
const aiReady = ref<boolean | null>(null)
const form = reactive({
  positionType: 'backend',
  interviewType: 'technical',
  difficulty: 2,
  questionCount: 3,
  resumeEnabled: false,
  codingEnabled: true,
  followupMax: 2,
})

/** 已解析且生效的简历（简历驱动/项目面前置条件） */
const activeResume = ref<ResumeVO | null>(null)
const resumeLoading = ref(false)
const hasActiveResume = computed(() => activeResume.value !== null)
const isProject = computed(() => form.interviewType === 'project')

watch(isProject, (project) => {
  if (project) {
    form.resumeEnabled = true
  } else if (!hasActiveResume.value) {
    form.resumeEnabled = false
  }
})

/** 列表状态过滤：未完成走 active 分组，其余映射到单个 status */
function listFilterParams(): { status?: number; active?: boolean } {
  switch (listFilter.value) {
    case 'active':
      return { active: true }
    case 'created':
      return { status: 0 }
    case 'running':
      return { status: 1 }
    case 'interrupted':
      return { status: 3 }
    case 'finished':
      return { status: 2 }
    default:
      return {}
  }
}

async function load() {
  loading.value = true
  try {
    list.value = await interviewApi.page({
      pageNum: pageNum.value,
      pageSize,
      ...listFilterParams(),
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
    stats.value = await interviewApi.stats()
  } catch {
    /* 拦截器已提示，卡片显示 — */
  } finally {
    statsLoading.value = false
  }
}

async function openCreate() {
  dialogVisible.value = true
  aiReady.value = null
  void checkAiReady().then((ready) => {
    if (dialogVisible.value) aiReady.value = ready
  })
  resumeLoading.value = true
  try {
    const resumes = await resumeApi.list()
    activeResume.value =
      resumes.find((r) => r.isActive === 1 && r.parseStatus === 1) || null
  } catch {
    activeResume.value = null
  } finally {
    resumeLoading.value = false
  }
  if (isProject.value) form.resumeEnabled = true
  else if (!hasActiveResume.value) form.resumeEnabled = false
}

function goResume() {
  dialogVisible.value = false
  router.push('/resume')
}

async function onCreate() {
  // 前置校验：必须存在默认可用的 AI Key，否则不创建不可用的面试会话
  if (!(await ensureAiReady('创建模拟面试'))) return
  // 前置校验：项目面必须有已解析的生效简历；普通面简历驱动同理
  if ((isProject.value || form.resumeEnabled) && !hasActiveResume.value) {
    ElMessage.warning(
      isProject.value
        ? '项目深挖面需要先上传并激活一份已解析的简历'
        : '未检测到已解析的生效简历，请先在「简历管理」中上传并激活',
    )
    return
  }
  creating.value = true
  try {
    const vo = await interviewApi.create({
      positionType: form.positionType,
      interviewType: form.interviewType,
      difficulty: form.difficulty,
      questionCount: form.questionCount,
      resumeEnabled: form.resumeEnabled,
      config: { codingEnabled: form.codingEnabled, followupMax: form.followupMax },
    })
    ElMessage.success('面试已创建')
    dialogVisible.value = false
    router.push(`/interviews/${vo.sessionId}`)
  } catch {
    /* 拦截器已提示 */
  } finally {
    creating.value = false
  }
}

function enter(row: InterviewSessionVO) {
  router.push(`/interviews/${row.sessionId}`)
}

function fmt(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

/* ---------------- 成绩趋势 + 四维雷达 ---------------- */
const DIMS = ['basics', 'depth', 'coding', 'expression'] as const
type DimKey = (typeof DIMS)[number]
const DIM_NAMES: Record<DimKey, string> = {
  basics: '基础知识',
  depth: '深度理解',
  coding: '编码能力',
  expression: '表达能力',
}
const DIM_COLORS: Record<DimKey, string> = {
  basics: '#5b8ff9',
  depth: '#7c6ce0',
  coding: '#f6bd16',
  expression: '#e8684a',
}

/** 后端按时间倒序返回，反转成从左到右的时间轴 */
const history = computed(() => [...(stats.value?.history || [])].reverse())
const hasHistory = computed(() => history.value.length > 0)

/** 平均分最低的维度，直接回答“哪个维度拖后腿” */
const weakestText = computed(() => {
  const avg = stats.value?.dimensionAvg || {}
  let weakest: { key: DimKey; value: number } | null = null
  for (const key of DIMS) {
    const v = avg[key]
    if (v == null) continue
    if (!weakest || v < weakest.value) weakest = { key, value: v }
  }
  return weakest ? `最弱：${DIM_NAMES[weakest.key]} ${Math.round(weakest.value)} 分` : ''
})

const trendEl = ref<HTMLDivElement>()
const radarEl = ref<HTMLDivElement>()
let trendChart: EChartsInstance | null = null
let radarChart: EChartsInstance | null = null

function shortDate(t: string | null) {
  if (!t) return ''
  const m = t.match(/\d{4}-(\d{2})-(\d{2})/)
  return m ? `${m[1]}-${m[2]}` : t
}

function renderTrend(echarts: EChartsModule) {
  if (!trendEl.value) return
  trendChart = trendChart || echarts.init(trendEl.value)
  const items = history.value
  trendChart.setOption(
    {
      grid: { left: 42, right: 14, top: 46, bottom: 26 },
      tooltip: { trigger: 'axis' },
      legend: {
        top: 0,
        itemWidth: 14,
        itemHeight: 8,
        textStyle: { color: '#52605a', fontSize: 11 },
      },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: items.map((h) => shortDate(h.reportedAt) || `#${h.sessionId}`),
        axisLine: { lineStyle: { color: '#cfd8d2' } },
        axisLabel: { color: '#7a8880', fontSize: 11 },
      },
      yAxis: {
        type: 'value',
        min: 0,
        max: 100,
        axisLabel: { color: '#7a8880' },
        splitLine: { lineStyle: { color: '#eef2ef' } },
      },
      series: [
        {
          name: '总分',
          type: 'line',
          smooth: true,
          symbolSize: 5,
          connectNulls: true,
          data: items.map((h) => h.overallScore),
          lineStyle: { width: 2.5, color: '#00a870' },
          itemStyle: { color: '#00a870' },
          areaStyle: { opacity: 0.06, color: '#00a870' },
        },
        ...DIMS.map((key) => ({
          name: DIM_NAMES[key],
          type: 'line',
          smooth: true,
          symbol: 'none',
          connectNulls: true,
          data: items.map((h) => h.dimensionScores?.[key] ?? null),
          lineStyle: { width: 1.4, color: DIM_COLORS[key] },
          itemStyle: { color: DIM_COLORS[key] },
        })),
      ],
    },
    true,
  )
}

function renderRadar(echarts: EChartsModule) {
  if (!radarEl.value) return
  radarChart = radarChart || echarts.init(radarEl.value)
  const avg = stats.value?.dimensionAvg || {}
  const latest = history.value[history.value.length - 1]?.dimensionScores || {}
  radarChart.setOption(
    {
      tooltip: {},
      legend: {
        top: 0,
        itemWidth: 14,
        itemHeight: 8,
        textStyle: { color: '#52605a', fontSize: 11 },
      },
      radar: {
        indicator: DIMS.map((key) => ({ name: DIM_NAMES[key], max: 100 })),
        radius: '62%',
        center: ['50%', '57%'],
        axisName: { color: '#52605a', fontSize: 12 },
        splitLine: { lineStyle: { color: '#e4e9e5' } },
        splitArea: { areaStyle: { color: 'transparent' } },
        axisLine: { lineStyle: { color: '#cfd8d2' } },
      },
      series: [
        {
          type: 'radar',
          data: [
            {
              name: '平均分',
              value: DIMS.map((key) => Math.round(avg[key] ?? 0)),
              areaStyle: { opacity: 0.22, color: '#00a870' },
              lineStyle: { color: '#00a870', width: 2 },
              itemStyle: { color: '#00a870' },
              symbolSize: 4,
            },
            {
              name: '最近一次',
              value: DIMS.map((key) => Math.round(latest[key] ?? 0)),
              areaStyle: { opacity: 0.07, color: '#f6bd16' },
              lineStyle: { color: '#f6bd16', width: 1.5, type: 'dashed' },
              itemStyle: { color: '#f6bd16' },
              symbolSize: 3,
            },
          ],
        },
      ],
    },
    true,
  )
}

/** 有历史数据时才下载并渲染 ECharts，无数据不加载图表资源 */
async function renderCharts() {
  if (!hasHistory.value) return
  try {
    const echarts = await loadCharts()
    if (!hasHistory.value) return
    renderTrend(echarts)
    renderRadar(echarts)
  } catch {
    /* 图表资源加载失败不影响列表与统计 */
  }
}

watch(
  () => stats.value,
  async () => {
    await nextTick()
    if (!hasHistory.value) {
      trendChart?.dispose()
      trendChart = null
      radarChart?.dispose()
      radarChart = null
      return
    }
    void renderCharts()
  },
)

function onResize() {
  trendChart?.resize()
  radarChart?.resize()
}

onMounted(() => {
  load()
  loadStats()
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  trendChart?.dispose()
  trendChart = null
  radarChart?.dispose()
  radarChart = null
})
</script>

<template>
  <div class="page">
    <!-- 页头 -->
    <div class="page-hero">
      <div class="hero-text">
        <h1 class="page-title">模拟面试</h1>
        <p class="page-desc">AI 面试官多轮追问 · 八股 + 算法 + 项目全覆盖 · 结束即出四维报告</p>
      </div>
      <el-button type="primary" size="large" data-testid="create-interview" @click="openCreate">
        <span class="plus">＋</span>&nbsp;开始新面试
      </el-button>
    </div>

    <!-- 数据卡片：点击筛选列表 -->
    <div class="stats" v-loading="statsLoading">
      <div
        class="stat-card clickable"
        :class="{ on: listFilter === 'all' }"
        role="button"
        tabindex="0"
        title="查看全部场次"
        @click="selectFilter('all')"
        @keydown.enter.prevent="selectFilter('all')"
      >
        <span class="stat-num">{{ stats?.totalCount ?? list.total }}</span>
        <span class="stat-label">累计场次</span>
      </div>
      <div
        class="stat-card clickable"
        :class="{ on: listFilter === 'active' }"
        role="button"
        tabindex="0"
        title="查看待开始 / 进行中 / 中断可恢复场次"
        @click="selectFilter('active')"
        @keydown.enter.prevent="selectFilter('active')"
      >
        <span class="stat-num">{{ stats?.activeCount ?? '—' }}</span>
        <span class="stat-label">未完成场次</span>
      </div>
      <div
        class="stat-card clickable"
        :class="{ on: listFilter === 'finished' }"
        role="button"
        tabindex="0"
        title="查看已完成场次"
        @click="selectFilter('finished')"
        @keydown.enter.prevent="selectFilter('finished')"
      >
        <span class="stat-num">{{ stats?.finishedCount ?? '—' }}</span>
        <span class="stat-label">已完成</span>
      </div>
      <div class="stat-card">
        <span class="stat-num">{{ stats?.avgScore ?? '—' }}</span>
        <span class="stat-label">已结束平均分</span>
      </div>
    </div>

    <!-- 成绩趋势 + 四维能力 -->
    <div v-if="hasHistory" class="insight-grid">
      <section class="insight-card">
        <div class="insight-head">
          <h2>成绩趋势</h2>
          <span class="insight-hint">最近 {{ history.length }} 次已完成面试 · 点击图例切换维度</span>
        </div>
        <div ref="trendEl" class="chart trend-chart" data-testid="score-trend" />
      </section>
      <section class="insight-card">
        <div class="insight-head">
          <h2>四维能力</h2>
          <span class="insight-hint">{{ weakestText || '平均 vs 最近一次' }}</span>
        </div>
        <div ref="radarEl" class="chart radar-chart" data-testid="dimension-radar" />
      </section>
    </div>

    <!-- 状态筛选 -->
    <div class="status-tabs" role="tablist" aria-label="按状态筛选面试">
      <button
        v-for="f in STATUS_TABS"
        :key="f.value"
        class="status-tab"
        :class="{ on: listFilter === f.value }"
        role="tab"
        :aria-selected="listFilter === f.value"
        @click="selectFilter(f.value)"
      >
        {{ f.label }}
      </button>
    </div>

    <!-- 列表 -->
    <div class="table-card" data-testid="interview-table">
      <el-table :data="list.records" v-loading="loading">
        <el-table-column label="场次" width="90">
          <template #default="{ row }">
            <span class="session-id">#{{ row.sessionId }}</span>
          </template>
        </el-table-column>
        <el-table-column label="岗位 / 类型" min-width="200">
          <template #default="{ row }">
            <div class="session-info">
              <span class="session-type">{{ TYPE_LABEL[row.interviewType] || row.interviewType }}</span>
              <span class="session-pos">{{ POSITION_LABEL[row.positionType] || row.positionType }}</span>
            </div>
          </template>
        </el-table-column>
        <el-table-column label="难度" width="90">
          <template #default="{ row }">
            <span class="diff" :data-d="row.difficulty">{{ ['简单', '中等', '困难'][row.difficulty - 1] || '-' }}</span>
          </template>
        </el-table-column>
        <el-table-column label="题数" prop="questionCount" width="80" align="center" />
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag
              :type="STATUS_TAG[row.status]"
              size="small"
              effect="light"
              :class="{ 'status-ended': row.status === 2 }"
              >{{ STATUS_LABEL[row.status] }}</el-tag
            >
          </template>
        </el-table-column>
        <el-table-column label="总分" width="90" align="center">
          <template #default="{ row }">
            <span v-if="row.overallScore != null" class="score">{{ row.overallScore }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="开始时间" width="170">
          <template #default="{ row }">
            <span class="time">{{ fmt(row.startedAt) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="" width="130">
          <template #default="{ row }">
            <el-button size="small" type="primary" link @click="enter(row as InterviewSessionVO)">
              {{ row.status === 2 ? '查看报告 →' : '进入面试 →' }}
            </el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="还没有面试记录，点击右上角开始第一场" :image-size="90" />
        </template>
      </el-table>
    </div>

    <el-pagination
      class="pager"
      background
      layout="prev, pager, next, total"
      :total="list.total"
      :page-size="pageSize"
      :current-page="pageNum"
      @current-change="changePage"
    />

    <!-- 新建面试 -->
    <el-dialog v-model="dialogVisible" title="开始新面试" width="520px">
      <el-alert
        v-if="aiReady === false"
        class="ai-tip"
        type="warning"
        :closable="false"
        show-icon
        title="当前没有默认可用的 AI Key，创建后将无法启动面试"
      >
        <template #default>
          请先在「模型配置」添加 Key 并设为默认；直接点创建只会提示，不会丢失当前表单。
        </template>
      </el-alert>
      <el-form label-width="110px">
        <el-form-item label="岗位方向">
          <el-select v-model="form.positionType" style="width: 220px">
            <el-option
              v-for="opt in POSITION_OPTIONS"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="面试类型">
          <el-select v-model="form.interviewType" style="width: 220px">
            <el-option label="技术综合面" value="technical" />
            <el-option label="八股专项面" value="bagu" />
            <el-option label="项目深挖面" value="project" />
            <el-option label="HR 行为面" value="hr" />
          </el-select>
        </el-form-item>
        <el-alert
          v-if="isProject"
          class="project-tip"
          :type="hasActiveResume ? 'info' : 'warning'"
          :closable="false"
          show-icon
        >
          <template #title>
            {{
              hasActiveResume
                ? '项目深挖面将基于当前生效简历的项目亮点出题'
                : '项目深挖面需要先上传并激活一份已解析的简历'
            }}
          </template>
          <template v-if="!hasActiveResume" #default>
            <el-button link type="primary" size="small" @click="goResume">去简历管理</el-button>
          </template>
        </el-alert>
        <el-form-item v-if="form.interviewType !== 'project'" label="难度">
          <el-radio-group v-model="form.difficulty">
            <el-radio-button :value="1">简单</el-radio-button>
            <el-radio-button :value="2">中等</el-radio-button>
            <el-radio-button :value="3">困难</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="form.interviewType !== 'project'" label="题目数量">
          <el-input-number v-model="form.questionCount" :min="1" :max="10" />
        </el-form-item>
        <el-form-item v-if="form.interviewType !== 'project'" label="包含算法题">
          <el-switch v-model="form.codingEnabled" />
        </el-form-item>
        <el-form-item label="简历驱动">
          <el-switch
            v-model="form.resumeEnabled"
            :disabled="isProject || !hasActiveResume || resumeLoading"
          />
          <span class="tip">
            <template v-if="isProject">项目面强制使用生效简历</template>
            <template v-else-if="resumeLoading">正在检查生效简历…</template>
            <template v-else-if="!hasActiveResume">
              未检测到已解析的生效简历，
              <el-button link type="primary" size="small" @click="goResume">去上传 / 激活</el-button>
            </template>
            <template v-else>开启后按简历技能加权抽题</template>
          </span>
        </el-form-item>
        <el-form-item label="追问上限">
          <el-input-number v-model="form.followupMax" :min="0" :max="3" />
          <span class="tip">每题最多追问次数</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button
          type="primary"
          :loading="creating"
          :disabled="isProject && !hasActiveResume"
          data-testid="confirm-create"
          @click="onCreate"
          >开始面试</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  max-width: var(--ci-page-max);
  margin: 0 auto;
  padding: 36px 24px 48px;
}

/* ---------- 页头 ---------- */
.page-hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  margin-bottom: 28px;
  flex-wrap: wrap;
}
.page-title {
  margin: 0 0 8px;
  font-size: 28px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ci-text);
}
.page-desc {
  margin: 0;
  font-size: 14px;
  color: var(--ci-text-3);
}
.plus {
  font-size: 16px;
}

/* ---------- 数据卡片 ---------- */
.stats {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 20px;
  max-width: 760px;
}
.stat-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 16px 20px;
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  transition: border-color 0.2s ease, transform 0.2s ease, background 0.2s ease;
}
.stat-card.clickable {
  cursor: pointer;
}
.stat-card.clickable:hover {
  border-color: rgba(0, 168, 112, 0.45);
  transform: translateY(-2px);
}
.stat-card.clickable:focus-visible {
  outline: none;
  border-color: var(--ci-primary);
  box-shadow: 0 0 0 2px rgba(0, 168, 112, 0.18);
}
/* 当前筛选态 */
.stat-card.on {
  border-color: rgba(0, 168, 112, 0.55);
  background: var(--ci-primary-soft);
  box-shadow: 0 0 0 1px rgba(0, 168, 112, 0.25) inset;
}
.stat-num {
  font-size: 26px;
  font-weight: 800;
  background: var(--ci-gradient);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}
.stat-label {
  font-size: 12px;
  color: var(--ci-text-3);
  letter-spacing: 0.04em;
}

/* ---------- 成绩趋势 / 四维雷达 ---------- */
.insight-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.4fr) minmax(0, 1fr);
  gap: 14px;
  margin-bottom: 20px;
}
.insight-card {
  min-width: 0;
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 16px 18px 6px;
}
.insight-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 2px;
}
.insight-head h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ci-text);
}
.insight-hint {
  font-size: 12px;
  color: var(--ci-text-3);
}
.chart {
  width: 100%;
}
.trend-chart,
.radar-chart {
  height: 260px;
}
.status-tabs {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px;
  padding: 3px;
  margin-bottom: 14px;
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  border-radius: 10px;
}
.status-tab {
  border: none;
  background: transparent;
  padding: 6px 14px;
  border-radius: 7px;
  font-size: 13px;
  color: var(--ci-text-3);
  cursor: pointer;
  transition: all 0.18s ease;
}
.status-tab:hover {
  color: var(--ci-text);
}
.status-tab.on {
  background: var(--ci-surface);
  color: var(--ci-primary-strong);
  font-weight: 600;
  box-shadow: 0 1px 4px rgba(20, 40, 30, 0.08);
}

/* ---------- 列表 ---------- */
.table-card {
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  padding: 8px 20px 4px;
}
.session-id {
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 13px;
  color: var(--ci-text-3);
}
.session-info {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.session-type {
  font-weight: 600;
  font-size: 14px;
  color: var(--ci-text);
}
.session-pos {
  font-size: 12px;
  color: var(--ci-text-3);
}
.diff {
  font-size: 13px;
  font-weight: 600;
}
.diff[data-d='1'] {
  color: var(--ci-success);
}
.diff[data-d='2'] {
  color: var(--ci-warning);
}
.diff[data-d='3'] {
  color: var(--ci-danger);
}
.score {
  font-size: 17px;
  font-weight: 800;
  color: var(--ci-primary-strong);
}
.muted {
  color: var(--ci-text-3);
}
.time {
  font-size: 13px;
  color: var(--ci-text-3);
  font-variant-numeric: tabular-nums;
}

.pager {
  margin-top: 18px;
  justify-content: flex-end;
}
.tip {
  margin-left: 10px;
  color: var(--ci-text-3);
  font-size: 12px;
}
.project-tip {
  width: calc(100% - 110px);
  margin: -4px 0 18px 110px;
}
.ai-tip {
  margin-bottom: 16px;
}

/* 已结束：沿用 light 标签结构，只把主色换成加深天蓝 */
.status-ended.el-tag--primary {
  --el-tag-bg-color: rgba(14, 165, 233, 0.1);
  --el-tag-border-color: rgba(14, 165, 233, 0.2);
  --el-tag-text-color: #0ea5e9;
}

@media (max-width: 980px) {
  .stats {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    max-width: none;
  }
  .insight-grid {
    grid-template-columns: 1fr;
  }
}
</style>
