<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { dashboardApi, interviewApi, planApi } from '@/api'
import type { DashboardVO, InterviewSessionVO, PlanItemVO, StudyPlanVO } from '@/types'

const router = useRouter()

const TYPE_LABEL: Record<string, string> = {
  technical: '技术综合面',
  bagu: '八股专项面',
  project: '项目深挖面',
  hr: 'HR 行为面',
}
const STATUS_LABEL: Record<number, string> = { 0: '待开始', 1: '进行中', 2: '已结束', 3: '可恢复' }
const STATUS_TAG: Record<number, string> = { 0: 'info', 1: 'success', 2: '', 3: 'warning' }

/* ---------------- 数据 ---------------- */
const dash = ref<DashboardVO | null>(null)
const recent = ref<InterviewSessionVO[]>([])
const activePlan = ref<StudyPlanVO | null>(null)
const todoItems = ref<PlanItemVO[]>([])
const loading = ref(true)
const checking = ref(0)

const greeting = computed(() => {
  const h = new Date().getHours()
  if (h < 6) return '夜深了'
  if (h < 12) return '早上好'
  if (h < 14) return '中午好'
  if (h < 18) return '下午好'
  return '晚上好'
})

const correctRate = computed(() => {
  const r = dash.value?.overallCorrectRate
  return r == null ? '—' : `${Math.round(r * 100)}%`
})

const avgScore = computed(() =>
  dash.value?.avgInterviewScore == null ? '—' : Number(dash.value!.avgInterviewScore).toFixed(0),
)

async function load() {
  loading.value = true
  try {
    // 三类数据独立容错：一项失败不影响其他板块
    const [d, page, plans] = await Promise.allSettled([
      dashboardApi.get(),
      interviewApi.page({ pageNum: 1, pageSize: 5 }),
      planApi.list(),
    ])
    if (d.status === 'fulfilled') dash.value = d.value
    if (page.status === 'fulfilled') recent.value = page.value.records
    if (plans.status === 'fulfilled') {
      const plan = plans.value.find((p) => p.status === 1) || plans.value[0] || null
      if (plan) {
        activePlan.value = plan.items?.length ? plan : await planApi.detail(plan.id).catch(() => plan)
        todoItems.value = (activePlan.value?.items || []).filter((i) => i.status === 0).slice(0, 5)
      }
    }
  } finally {
    loading.value = false
  }
}

async function checkItem(item: PlanItemVO) {
  if (!activePlan.value) return
  checking.value = item.id
  try {
    await planApi.check(activePlan.value.id, item.id)
    item.status = 1
    todoItems.value = todoItems.value.filter((i) => i.id !== item.id)
    ElMessage.success('打卡完成')
  } catch {
    /* 拦截器已提示 */
  } finally {
    checking.value = 0
  }
}

function fmt(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

const quickEntries = [
  { path: '/interviews', title: '开始模拟面试', desc: 'AI 多轮追问 · 即出报告', icon: 'mic', hot: true },
  { path: '/practice', title: '刷题', desc: '选择 · 简答 · 算法判题', icon: 'code' },
  { path: '/study', title: '学习中心', desc: '掌握度 · 学习计划', icon: 'book' },
  { path: '/resume', title: '我的简历', desc: '上传解析 · 简历驱动面试', icon: 'doc' },
]

onMounted(load)
</script>

<template>
  <div class="page" v-loading="loading">
    <!-- 问候 hero -->
    <section class="hero">
      <div class="hero-text">
        <h1 class="hero-title">{{ greeting }}，继续你的求职计划</h1>
        <p class="hero-sub">
          已打卡 <b>{{ dash?.quizDays ?? '—' }}</b> 天 · 累计刷题 <b>{{ dash?.totalQuestions ?? '—' }}</b> 道
          · 正确率 <b>{{ correctRate }}</b> · 平均面试分 <b>{{ avgScore }}</b>
        </p>
      </div>
      <el-button type="primary" size="large" data-testid="hero-start" @click="router.push('/interviews')">
        开始新面试 →
      </el-button>
    </section>

    <!-- 快捷入口 -->
    <section class="entries">
      <button
        v-for="e in quickEntries"
        :key="e.path"
        class="entry"
        :class="{ hot: e.hot }"
        @click="router.push(e.path)"
      >
        <span class="entry-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" width="20" height="20" fill="none">
            <template v-if="e.icon === 'mic'">
              <rect x="9" y="3" width="6" height="11" rx="3" stroke="currentColor" stroke-width="1.8" />
              <path d="M5 11a7 7 0 0 0 14 0M12 18v3" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
            </template>
            <template v-else-if="e.icon === 'code'">
              <path d="M8 7l-5 5 5 5M16 7l5 5-5 5" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
            </template>
            <template v-else-if="e.icon === 'book'">
              <path d="M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2V5z" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              <path d="M4 19a2 2 0 0 1 2-2h13" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
            </template>
            <template v-else>
              <path d="M6 3h8l4 4v14H6V3z" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              <path d="M14 3v4h4M9 12h6M9 16h6" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" />
            </template>
          </svg>
        </span>
        <span class="entry-main">
          <span class="entry-title">{{ e.title }}<i v-if="e.hot" class="flame">常用</i></span>
          <span class="entry-desc">{{ e.desc }}</span>
        </span>
        <span class="entry-arrow">→</span>
      </button>
    </section>

    <!-- 双栏：最近面试 + 今日待办 -->
    <section class="cols">
      <div class="panel">
        <div class="panel-head">
          <h3>最近面试</h3>
          <el-button link type="primary" @click="router.push('/interviews')">全部记录 →</el-button>
        </div>
        <template v-if="recent.length">
          <div v-for="s in recent" :key="s.sessionId" class="session-row" @click="router.push(`/interviews/${s.sessionId}`)">
            <div class="session-main">
              <span class="session-type">{{ TYPE_LABEL[s.interviewType] || s.interviewType }}</span>
              <span class="session-time">{{ fmt(s.startedAt || s.createdAt) }}</span>
            </div>
            <div class="session-side">
              <span v-if="s.overallScore != null" class="session-score">{{ s.overallScore }} 分</span>
              <el-tag :type="(STATUS_TAG[s.status] as any)" size="small" effect="light">
                {{ STATUS_LABEL[s.status] }}
              </el-tag>
            </div>
          </div>
        </template>
        <el-empty v-else description="还没有面试记录，从上面的快捷入口开始第一场" :image-size="80" />
      </div>

      <div class="side-col">
        <div class="panel">
          <div class="panel-head">
            <h3>今日待办</h3>
            <el-button v-if="activePlan" link type="primary" @click="router.push('/study')">学习计划 →</el-button>
          </div>
          <template v-if="todoItems.length">
            <div v-for="i in todoItems" :key="i.id" class="todo-row">
              <button class="todo-check" :disabled="checking === i.id" title="完成打卡" @click="checkItem(i)">✓</button>
              <span class="todo-text">{{ i.content }}</span>
            </div>
          </template>
          <el-empty
            v-else
            :description="activePlan ? '今日待办已完成，去学习中心看看' : '还没有学习计划，到学习中心生成一份'"
            :image-size="70"
          />
        </div>

        <div v-if="dash?.weakPoints?.length" class="panel">
          <div class="panel-head"><h3>待加强知识点</h3></div>
          <div v-for="kp in dash.weakPoints.slice(0, 4)" :key="kp.kpId" class="kp-row">
            <span class="kp-name">{{ kp.kpName }}</span>
            <span class="kp-bar"><i :style="{ width: Math.max(4, Math.round(kp.mastery * 100)) + '%' }" /></span>
            <span class="kp-val">{{ Math.round(kp.mastery * 100) }}%</span>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
.page {
  max-width: 1160px;
  margin: 0 auto;
  padding: 32px 28px 48px;
}

/* ---------- hero ---------- */
.hero {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  flex-wrap: wrap;
  padding: 26px 28px;
  margin-bottom: 20px;
  border-radius: var(--ci-radius);
  border: 1px solid rgba(0, 168, 112, 0.22);
  background: linear-gradient(120deg, rgba(43, 217, 138, 0.12), rgba(0, 168, 112, 0.05) 55%, transparent);
}
.hero-title {
  margin: 0 0 8px;
  font-size: 26px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--ci-text);
}
.hero-sub {
  margin: 0;
  font-size: 14px;
  color: var(--ci-text-3);
}
.hero-sub b {
  color: var(--ci-primary-strong);
  font-weight: 700;
}

/* ---------- 快捷入口 ---------- */
.entries {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(216px, 1fr));
  gap: 14px;
  margin-bottom: 20px;
}
.entry {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 16px;
  min-width: 0;
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  cursor: pointer;
  text-align: left;
  transition: border-color 0.2s ease, transform 0.2s ease, box-shadow 0.2s ease;
}
.entry:hover {
  border-color: rgba(0, 168, 112, 0.45);
  transform: translateY(-2px);
  box-shadow: 0 8px 22px rgba(0, 168, 112, 0.1);
}
.entry.hot {
  border-color: rgba(0, 168, 112, 0.4);
  background: linear-gradient(135deg, rgba(43, 217, 138, 0.08), var(--ci-surface) 60%);
}
.entry-icon {
  display: grid;
  place-items: center;
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: var(--ci-primary-soft);
  color: var(--ci-primary-strong);
  flex-shrink: 0;
}
.entry-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.entry-title {
  font-size: 14.5px;
  font-weight: 700;
  color: var(--ci-text);
  display: flex;
  align-items: center;
  gap: 8px;
}
.flame {
  font-style: normal;
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 8px;
  border-radius: 999px;
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
}
.entry-desc {
  font-size: 12px;
  color: var(--ci-text-3);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.entry-arrow {
  color: var(--ci-text-3);
  font-size: 15px;
  transition: transform 0.2s ease;
}
.entry:hover .entry-arrow {
  transform: translateX(3px);
  color: var(--ci-primary-strong);
}

/* ---------- 双栏 ---------- */
.cols {
  display: grid;
  grid-template-columns: 1.5fr 1fr;
  gap: 14px;
  align-items: start;
}
.side-col {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.panel {
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  padding: 18px 20px;
}
.panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}
.panel-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 700;
  color: var(--ci-text);
}

.session-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 4px;
  border-top: 1px solid var(--ci-border);
  cursor: pointer;
  transition: background 0.15s ease;
  border-radius: 8px;
}
.session-row:hover {
  background: var(--ci-bg-soft);
}
.session-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
}
.session-type {
  font-size: 14px;
  font-weight: 600;
  color: var(--ci-text);
}
.session-time {
  font-size: 12px;
  color: var(--ci-text-3);
  font-variant-numeric: tabular-nums;
}
.session-side {
  display: flex;
  align-items: center;
  gap: 10px;
}
.session-score {
  font-size: 15px;
  font-weight: 800;
  color: var(--ci-primary-strong);
}

.todo-row {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  padding: 10px 2px;
  border-top: 1px solid var(--ci-border);
}
.todo-row:first-of-type {
  border-top: none;
}
.todo-check {
  display: grid;
  place-items: center;
  width: 22px;
  height: 22px;
  margin-top: 1px;
  border: 1.5px solid var(--ci-border-strong, #cfd8d2);
  border-radius: 7px;
  background: transparent;
  color: transparent;
  font-size: 12px;
  cursor: pointer;
  transition: all 0.18s ease;
  flex-shrink: 0;
}
.todo-check:hover {
  border-color: var(--ci-primary);
  color: var(--ci-primary);
}
.todo-text {
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--ci-text-2);
}

.kp-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 0;
}
.kp-name {
  width: 92px;
  font-size: 13px;
  color: var(--ci-text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex-shrink: 0;
}
.kp-bar {
  flex: 1;
  height: 7px;
  border-radius: 4px;
  background: var(--ci-bg-soft);
  overflow: hidden;
}
.kp-bar i {
  display: block;
  height: 100%;
  border-radius: 4px;
  background: var(--ci-gradient);
}
.kp-val {
  width: 40px;
  text-align: right;
  font-size: 12px;
  color: var(--ci-text-3);
  font-variant-numeric: tabular-nums;
}

@media (max-width: 1024px) {
  .cols {
    grid-template-columns: 1fr;
  }
}
</style>
