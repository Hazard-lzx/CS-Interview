<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { dashboardApi, planApi, profileApi } from '@/api'
import { POSITION_LABEL, POSITION_OPTIONS } from '@/constants/position'
import { ensureAiReady } from '@/utils/aiReady'
import type { DashboardVO, PlanItemVO, StudyPlanVO, UserProfileVO } from '@/types'

const router = useRouter()

const RESOURCE_TAG: Record<string, { label: string; type: any }> = {
  quiz: { label: '八股复习', type: 'primary' },
  interview: { label: '模拟面试', type: 'warning' },
  review: { label: '错题回顾', type: 'danger' },
}

const profile = ref<UserProfileVO | null>(null)
const dashboard = ref<DashboardVO | null>(null)
const plans = ref<StudyPlanVO[]>([])
const loading = ref(false)

// 计划生成：触发后轮询列表直到新计划出现（异步生成，90s 兜底）
const generating = ref(false)
/** 页面是否已卸载：轮询循环据此停止，避免离页后继续请求/弹消息 */
let disposed = false
const genForm = reactive({ weeks: 4 })
const expandedId = ref<number | null>(null)
const planDetail = ref<StudyPlanVO | null>(null)

// 画像编辑
const profileDialog = ref(false)
const profileForm = reactive({ targetPosition: 'backend', examDeadline: '' as string | any, selfLevel: 2 })
/** 正在提交打卡的计划项 ID，防止重复请求 */
const checkingItems = ref<Set<number>>(new Set())

const pct = (v: number | null | undefined) =>
  v == null ? '-' : `${Math.round(v * 100)}%`

const totalDone = computed(() =>
  plans.value.reduce((s, p) => s + p.doneItems, 0),
)
const totalItems = computed(() =>
  plans.value.reduce((s, p) => s + p.totalItems, 0),
)

async function loadAll() {
  loading.value = true
  try {
    ;[profile.value, dashboard.value, plans.value] = await Promise.all([
      profileApi.get(),
      dashboardApi.get(),
      planApi.list(),
    ])
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

async function onGenerate() {
  if (!(await ensureAiReady('生成 AI 学习计划'))) return
  if (disposed) return
  generating.value = true
  const knownMax = Math.max(0, ...plans.value.map((p) => p.id))
  try {
    await planApi.generate(genForm.weeks)
    if (disposed) return
    ElMessage.success('计划生成中，通常需要几十秒')
    // 轮询最多 120s，等新计划落库；离页后立即停止，不再打接口/弹消息
    for (let i = 0; i < 60 && !disposed; i++) {
      await new Promise((r) => setTimeout(r, 2000))
      if (disposed) return
      const list = await planApi.list()
      if (disposed) return
      const created = list.find((p) => p.id > knownMax)
      if (created) {
        plans.value = list
        if (created.title.includes('离线模板')) {
          ElMessage.warning('AI 生成失败，已降级为离线模板计划，请检查模型配置')
        } else {
          ElMessage.success('计划已生成')
        }
        return
      }
    }
    if (disposed) return
    ElMessage.warning('生成耗时较长，请稍后刷新查看')
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (!disposed) generating.value = false
  }
}

async function toggleDetail(plan: StudyPlanVO) {
  if (expandedId.value === plan.id) {
    expandedId.value = null
    planDetail.value = null
    return
  }
  expandedId.value = plan.id
  try {
    planDetail.value = await planApi.detail(plan.id)
  } catch {
    /* 拦截器已提示 */
  }
}

async function onCheck(itemId: number) {
  const detail = planDetail.value
  if (!detail || checkingItems.value.has(itemId)) return
  const planId = detail.id
  checkingItems.value.add(itemId)
  try {
    const vo = await planApi.check(planId, itemId)
    const item = detail.items?.find((i) => i.id === itemId)
    const wasDone = item?.status === 1
    if (item) {
      item.status = vo.status
      item.completedAt = vo.completedAt
    }
    const plan = plans.value.find((p) => p.id === planId)
    const nowDone = vo.status === 1
    if (plan && item && wasDone !== nowDone) {
      plan.doneItems = Math.max(0, plan.doneItems + (nowDone ? 1 : -1))
    }
  } catch {
    /* 拦截器已提示 */
  } finally {
    checkingItems.value.delete(itemId)
  }
}

/** 弱项 / 强项 → 对应知识点题库 */
function goKp(kp: { kpId: number; kpName: string }) {
  router.push({
    path: '/practice',
    query: { tab: 'bank', kpId: String(kp.kpId), kpName: kp.kpName },
  })
}

/** 计划项 → 对应练习入口 */
function openPlanItem(plan: StudyPlanVO, item: PlanItemVO) {
  if (!item.resourceType) return
  if (item.resourceType === 'interview') {
    router.push('/interviews')
    return
  }
  const query: Record<string, string> = {
    tab: item.resourceType === 'review' ? 'wrong' : 'bank',
  }
  if (plan.targetPosition) query.positionType = plan.targetPosition
  const kpId = item.kpIds?.[0]
  if (kpId != null) query.kpId = String(kpId)
  if (item.resourceType === 'review') query.status = '1'
  router.push({ path: '/practice', query })
}

async function onDelete(plan: StudyPlanVO) {
  try {
    await ElMessageBox.confirm(
      `确认删除计划「${plan.title}」？删除后无法恢复。`,
      '删除学习计划',
      { type: 'warning' },
    )
  } catch {
    return
  }
  try {
    await planApi.remove(plan.id)
    if (expandedId.value === plan.id) {
      expandedId.value = null
      planDetail.value = null
    }
    plans.value = plans.value.filter((p) => p.id !== plan.id)
    ElMessage.success('计划已删除')
  } catch {
    /* 拦截器已提示 */
  }
}

function openProfile() {
  profileForm.targetPosition = profile.value?.targetPosition || 'backend'
  profileForm.examDeadline = profile.value?.examDeadline || ''
  profileForm.selfLevel = profile.value?.selfLevel || 2
  profileDialog.value = true
}

async function onSaveProfile() {
  try {
    profile.value = await profileApi.update({
      targetPosition: profileForm.targetPosition,
      examDeadline: profileForm.examDeadline || null,
      selfLevel: profileForm.selfLevel,
    })
    ElMessage.success('画像已保存')
    profileDialog.value = false
  } catch {
    /* 拦截器已提示 */
  }
}

onMounted(loadAll)
onBeforeUnmount(() => {
  disposed = true
})
</script>

<template>
  <div class="page" v-loading="loading">
    <!-- 页头 -->
    <div class="page-hero">
      <div>
        <h1 class="page-title">学习中心</h1>
        <p class="page-desc">掌握度画像 · 弱项追踪 · AI 生成个性化周计划</p>
      </div>
      <div class="hero-btns">
        <el-button @click="openProfile">备考画像</el-button>
        <el-button type="primary" @click="$router.push('/interviews')">去模拟面试</el-button>
      </div>
    </div>

    <!-- 仪表盘 -->
    <div class="stat-grid" data-testid="dashboard">
      <div class="stat-card c-indigo">
        <span class="stat-icon">📅</span>
        <div>
          <span class="stat-num">{{ dashboard?.quizDays ?? '—' }}</span>
          <span class="stat-label">刷题天数</span>
        </div>
      </div>
      <div class="stat-card c-violet">
        <span class="stat-icon">✏️</span>
        <div>
          <span class="stat-num">{{ dashboard?.totalQuestions ?? '—' }}</span>
          <span class="stat-label">累计刷题</span>
        </div>
      </div>
      <div class="stat-card c-cyan">
        <span class="stat-icon">🎯</span>
        <div>
          <span class="stat-num">{{ pct(dashboard?.overallCorrectRate) }}</span>
          <span class="stat-label">总正确率</span>
        </div>
      </div>
      <div class="stat-card c-emerald">
        <span class="stat-icon">🎤</span>
        <div>
          <span class="stat-num">{{ dashboard?.interviewCount ?? '—' }}</span>
          <span class="stat-label">面试场次</span>
        </div>
      </div>
      <div class="stat-card c-amber">
        <span class="stat-icon">🏆</span>
        <div>
          <span class="stat-num">{{ dashboard?.avgInterviewScore == null ? '—' : Math.round(dashboard.avgInterviewScore) }}</span>
          <span class="stat-label">面试均分</span>
        </div>
      </div>
    </div>

    <!-- 强弱项 -->
    <div class="dual-panel">
      <div class="panel">
        <h3 class="panel-title"><span class="dot bad" />弱项 TopN</h3>
        <el-empty v-if="!dashboard?.weakPoints?.length" description="暂无画像数据，先去刷几道题" :image-size="60" />
        <div
          v-for="p in dashboard?.weakPoints || []"
          :key="p.kpId"
          class="kp-row clickable"
          role="button"
          @click="goKp(p)"
        >
          <span class="kp-name">{{ p.kpName || `知识点#${p.kpId}` }}</span>
          <div class="kp-bar">
            <div class="bar-track">
              <div class="bar-fill bad" :style="{ width: Math.round(p.mastery * 100) + '%' }" />
            </div>
          </div>
          <span class="kp-pct bad">{{ Math.round(p.mastery * 100) }}%</span>
          <span class="kp-samples">{{ p.sampleCount }} 次</span>
          <span class="kp-go">→</span>
        </div>
      </div>
      <div class="panel">
        <h3 class="panel-title"><span class="dot good" />强项 TopN</h3>
        <el-empty v-if="!dashboard?.strongPoints?.length" description="暂无数据" :image-size="60" />
        <div
          v-for="p in dashboard?.strongPoints || []"
          :key="p.kpId"
          class="kp-row clickable"
          role="button"
          @click="goKp(p)"
        >
          <span class="kp-name">{{ p.kpName || `知识点#${p.kpId}` }}</span>
          <div class="kp-bar">
            <div class="bar-track">
              <div class="bar-fill good" :style="{ width: Math.round(p.mastery * 100) + '%' }" />
            </div>
          </div>
          <span class="kp-pct good">{{ Math.round(p.mastery * 100) }}%</span>
          <span class="kp-samples">{{ p.sampleCount }} 次</span>
          <span class="kp-go">→</span>
        </div>
      </div>
    </div>

    <!-- 计划看板 -->
    <div class="panel plans">
      <div class="plan-head">
        <h3 class="panel-title">学习计划 · 已完成 {{ totalDone }}/{{ totalItems }} 项</h3>
        <div class="gen-box">
          <span class="tip">周期</span>
          <el-input-number v-model="genForm.weeks" :min="1" :max="12" size="small" />
          <el-button type="primary" :loading="generating" data-testid="generate-plan" @click="onGenerate">
            {{ generating ? '生成中…' : '生成新计划' }}
          </el-button>
        </div>
      </div>

      <div class="plan-progress" v-if="totalItems">
        <div class="plan-progress-fill" :style="{ width: Math.round((totalDone / Math.max(totalItems, 1)) * 100) + '%' }" />
      </div>

      <el-empty v-if="!plans.length && !generating" description="还没有学习计划，点击右上角生成" />

      <div v-for="plan in plans" :key="plan.id" class="plan-card" :class="{ open: expandedId === plan.id }">
        <div class="plan-row" @click="toggleDetail(plan)">
          <div>
            <div class="plan-title" data-testid="plan-title">{{ plan.title }}</div>
            <div class="plan-meta">
              {{ POSITION_LABEL[plan.targetPosition] || plan.targetPosition }} ·
              {{ plan.deadline ? `截止 ${plan.deadline}` : '无截止' }} ·
              完成 {{ plan.doneItems }}/{{ plan.totalItems }}
            </div>
          </div>
          <div class="plan-right">
            <div class="plan-mini-bar" v-if="plan.totalItems">
              <div class="plan-mini-fill" :style="{ width: Math.round((plan.doneItems / plan.totalItems) * 100) + '%' }" />
            </div>
            <el-tag v-if="plan.status === 1" type="success" size="small" effect="dark">进行中</el-tag>
            <el-tag v-else-if="plan.status === 2" size="small" effect="dark">已完成</el-tag>
            <el-tag v-else type="info" size="small">已废弃</el-tag>
            <el-tag v-if="plan.title.includes('离线模板')" type="warning" size="small" effect="light"
              >离线模板</el-tag
            >
            <el-button
              class="plan-delete"
              size="small"
              link
              type="danger"
              data-testid="delete-plan"
              @click.stop="onDelete(plan)"
              >删除</el-button
            >
            <span class="chevron" :class="{ open: expandedId === plan.id }">▾</span>
          </div>
        </div>

        <div v-if="expandedId === plan.id && planDetail" class="plan-items">
          <template v-for="week in [...new Set((planDetail.items || []).map((i) => i.weekNo))].sort()" :key="week">
            <div class="week-title">第 {{ week }} 周</div>
            <div
              v-for="item in (planDetail.items || []).filter((i) => i.weekNo === week)"
              :key="item.id"
              class="item-row"
              :class="{ done: item.status === 1 }"
            >
              <el-checkbox
                :model-value="item.status === 1"
                :disabled="checkingItems.has(item.id)"
                data-testid="plan-item-check"
                @change="onCheck(item.id)"
              />
              <el-tag size="small" :type="RESOURCE_TAG[item.resourceType]?.type ?? 'info'" effect="plain" class="item-tag">
                {{ RESOURCE_TAG[item.resourceType]?.label || item.resourceType }}
              </el-tag>
              <span class="item-day">{{ item.dayNo ? `Day ${item.dayNo}` : '弹性' }}</span>
              <span
                class="item-content"
                :class="{ done: item.status === 1, linkable: !!item.resourceType }"
                @click="openPlanItem(plan, item)"
                >{{ item.content }}</span
              >
            </div>
          </template>
        </div>
      </div>
    </div>

    <!-- 画像编辑 -->
    <el-dialog v-model="profileDialog" title="备考画像" width="440px">
      <el-form label-width="100px">
        <el-form-item label="目标岗位">
          <el-select v-model="profileForm.targetPosition" style="width: 220px">
            <el-option
              v-for="opt in POSITION_OPTIONS"
              :key="opt.value"
              :label="opt.label"
              :value="opt.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="备考截止">
          <el-date-picker
            v-model="profileForm.examDeadline"
            type="date"
            value-format="YYYY-MM-DD"
            placeholder="可选"
          />
        </el-form-item>
        <el-form-item label="自评水平">
          <el-rate v-model="profileForm.selfLevel" :max="5" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="profileDialog = false">取消</el-button>
        <el-button type="primary" @click="onSaveProfile">保存</el-button>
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
.hero-btns {
  display: flex;
  gap: 10px;
}

/* ---------- 数据卡 ---------- */
.stat-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 14px;
  margin-bottom: 16px;
}
.stat-card {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 18px;
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  transition: transform 0.2s ease, border-color 0.2s ease;
}
.stat-card:hover {
  transform: translateY(-2px);
}
.stat-card.c-indigo:hover { border-color: rgba(0, 168, 112, 0.5); }
.stat-card.c-violet:hover { border-color: rgba(124, 92, 240, 0.45); }
.stat-card.c-cyan:hover { border-color: rgba(2, 132, 199, 0.45); }
.stat-card.c-emerald:hover { border-color: rgba(217, 119, 6, 0.45); }
.stat-card.c-amber:hover { border-color: rgba(236, 72, 153, 0.4); }
.stat-icon {
  display: grid;
  place-items: center;
  width: 44px;
  height: 44px;
  border-radius: 13px;
  font-size: 20px;
  flex-shrink: 0;
}
.c-indigo .stat-icon { background: rgba(0, 168, 112, 0.12); }
.c-violet .stat-icon { background: rgba(124, 92, 240, 0.1); }
.c-cyan .stat-icon { background: rgba(2, 132, 199, 0.1); }
.c-emerald .stat-icon { background: rgba(217, 119, 6, 0.1); }
.c-amber .stat-icon { background: rgba(236, 72, 153, 0.08); }
.stat-card > div {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.stat-num {
  font-size: 24px;
  font-weight: 800;
  color: var(--ci-text);
  font-variant-numeric: tabular-nums;
}
.stat-label {
  font-size: 12px;
  color: var(--ci-text-3);
}

/* ---------- 面板 ---------- */
.panel {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 20px 22px;
}
.panel-title {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0 0 16px;
  font-size: 15px;
  font-weight: 700;
  color: var(--ci-text);
}
.dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
}
.dot.bad {
  background: var(--ci-danger);
  box-shadow: 0 0 0 3px rgba(229, 72, 77, 0.15);
}
.dot.good {
  background: var(--ci-success);
  box-shadow: 0 0 0 3px rgba(22, 163, 74, 0.15);
}

.dual-panel {
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 14px;
  margin-bottom: 16px;
}

/* ---------- 掌握度行 ---------- */
.kp-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 12px;
}
.kp-row.clickable {
  cursor: pointer;
  border-radius: 8px;
  padding: 6px;
  margin: 0 -6px 6px;
  transition: background 0.15s ease;
}
.kp-row.clickable:hover {
  background: var(--ci-primary-soft);
}
.kp-go {
  font-size: 12px;
  color: var(--ci-text-3);
}
.kp-name {
  width: 130px;
  font-size: 13px;
  color: var(--ci-text-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  flex-shrink: 0;
}
.kp-bar {
  flex: 1;
}
.bar-track {
  height: 7px;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.1);
  overflow: hidden;
}
.bar-fill {
  height: 100%;
  border-radius: 999px;
  transition: width 0.6s cubic-bezier(0.4, 0, 0.2, 1);
}
.bar-fill.bad {
  background: linear-gradient(90deg, #f87171, #fb923c);
}
.bar-fill.good {
  background: linear-gradient(90deg, #00a870, #2bd98a);
}
.kp-pct {
  width: 42px;
  font-size: 12.5px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  text-align: right;
  flex-shrink: 0;
}
.kp-pct.bad { color: var(--ci-danger); }
.kp-pct.good { color: var(--ci-success); }
.kp-samples {
  width: 42px;
  color: var(--ci-text-3);
  font-size: 11.5px;
  text-align: right;
  flex-shrink: 0;
}

/* ---------- 计划 ---------- */
.plans {
  margin-top: 0;
}
.plan-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 14px;
  flex-wrap: wrap;
}
.gen-box {
  display: flex;
  align-items: center;
  gap: 8px;
}
.tip {
  color: var(--ci-text-3);
  font-size: 12px;
}
.plan-progress {
  height: 6px;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.1);
  overflow: hidden;
  margin-top: 4px;
}
.plan-progress-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--ci-gradient);
  box-shadow: 0 1px 6px rgba(0, 168, 112, 0.35);
  transition: width 0.6s ease;
}
.plan-card {
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  margin-top: 14px;
  overflow: hidden;
  transition: border-color 0.2s ease;
}
.plan-card.open {
  border-color: rgba(0, 168, 112, 0.45);
}
.plan-row {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 14px;
  padding: 14px 18px;
  cursor: pointer;
}
.plan-row:hover {
  background: var(--ci-primary-soft);
}
.plan-title {
  font-weight: 600;
  color: var(--ci-text);
}
.plan-meta {
  color: var(--ci-text-3);
  font-size: 12px;
  margin-top: 4px;
}
.plan-right {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-shrink: 0;
}
.plan-mini-bar {
  width: 90px;
  height: 5px;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.12);
  overflow: hidden;
}
.plan-mini-fill {
  height: 100%;
  border-radius: 999px;
  background: var(--ci-gradient);
}
.chevron {
  color: var(--ci-text-3);
  font-size: 12px;
  transition: transform 0.25s ease;
}
.chevron.open {
  transform: rotate(180deg);
}
.plan-items {
  border-top: 1px solid var(--ci-border);
  padding: 10px 18px 14px;
  background: var(--ci-bg-soft);
}
.week-title {
  font-size: 12.5px;
  font-weight: 700;
  color: var(--ci-primary-strong);
  margin: 12px 0 6px;
}
.item-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 6px 0;
  border-radius: 8px;
  transition: background 0.15s ease;
}
.item-row:hover {
  background: var(--ci-primary-soft);
}
.item-tag {
  flex-shrink: 0;
}
.item-day {
  flex-shrink: 0;
  width: 48px;
  color: var(--ci-text-3);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}
.item-content {
  font-size: 13.5px;
  color: var(--ci-text-2);
}
.item-content.linkable {
  cursor: pointer;
  transition: color 0.15s ease;
}
.item-content.linkable:hover {
  color: var(--ci-primary-strong);
}
.item-content.done {
  color: var(--ci-text-3);
  text-decoration: line-through;
}

@media (max-width: 980px) {
  .stat-grid {
    grid-template-columns: repeat(2, 1fr);
  }
  .dual-panel {
    grid-template-columns: 1fr;
  }
}
</style>
