<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { interviewApi } from '@/api'
import type { InterviewSessionVO, PageResult } from '@/types'

const router = useRouter()

const POSITION_LABEL: Record<string, string> = {
  backend: '后端',
  frontend: '前端',
  algorithm: '算法',
  qa: '测试',
  common: '通用',
}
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
const STATUS_TAG: Record<number, string> = { 0: 'info', 1: 'success', 2: '', 3: 'warning' }

const list = ref<PageResult<InterviewSessionVO>>({ total: 0, records: [] })
const loading = ref(false)
const pageNum = ref(1)
const pageSize = 10

const dialogVisible = ref(false)
const creating = ref(false)
const form = reactive({
  positionType: 'backend',
  interviewType: 'technical',
  difficulty: 2,
  questionCount: 3,
  resumeEnabled: false,
  codingEnabled: true,
  followupMax: 2,
})

async function load() {
  loading.value = true
  try {
    list.value = await interviewApi.page({ pageNum: pageNum.value, pageSize })
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function openCreate() {
  dialogVisible.value = true
}

async function onCreate() {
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

onMounted(load)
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

    <!-- 数据卡片 -->
    <div class="stats">
      <div class="stat-card">
        <span class="stat-num">{{ list.total }}</span>
        <span class="stat-label">累计场次</span>
      </div>
      <div class="stat-card">
        <span class="stat-num">{{ list.records.filter((r) => r.status === 1).length }}</span>
        <span class="stat-label">进行中</span>
      </div>
      <div class="stat-card">
        <span class="stat-num">{{ list.records.filter((r) => r.status === 2).length }}</span>
        <span class="stat-label">已完成</span>
      </div>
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
            <el-tag :type="(STATUS_TAG[row.status] as any)" size="small" effect="dark">{{
              STATUS_LABEL[row.status]
            }}</el-tag>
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
            <el-button size="small" type="primary" link @click="enter(row)">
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
      @current-change="(p: number) => { pageNum = p; load() }"
    />

    <!-- 新建面试 -->
    <el-dialog v-model="dialogVisible" title="开始新面试" width="520px">
      <el-form label-width="110px">
        <el-form-item label="岗位方向">
          <el-select v-model="form.positionType" style="width: 220px">
            <el-option label="后端开发" value="backend" />
            <el-option label="前端开发" value="frontend" />
            <el-option label="算法" value="algorithm" />
            <el-option label="测试开发" value="qa" />
          </el-select>
        </el-form-item>
        <el-form-item label="面试类型">
          <el-select v-model="form.interviewType" style="width: 220px">
            <el-option label="技术综合面" value="technical" />
            <el-option label="八股专项面" value="bagu" />
            <el-option label="项目深挖面" value="project" />
          </el-select>
        </el-form-item>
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
          <el-switch v-model="form.resumeEnabled" />
          <span class="tip">{{
            form.interviewType === 'project'
              ? '项目面必须使用生效简历，请先到「我的简历」上传并激活'
              : '开启后按简历技能加权抽题（需已激活简历）'
          }}</span>
        </el-form-item>
        <el-form-item label="追问上限">
          <el-input-number v-model="form.followupMax" :min="0" :max="3" />
          <span class="tip">每题最多追问次数</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" data-testid="confirm-create" @click="onCreate"
          >开始面试</el-button
        >
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page {
  max-width: 1120px;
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
  grid-template-columns: repeat(3, 1fr);
  gap: 14px;
  margin-bottom: 20px;
  max-width: 560px;
}
.stat-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 16px 20px;
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  transition: border-color 0.2s ease, transform 0.2s ease;
}
.stat-card:hover {
  border-color: rgba(0, 168, 112, 0.45);
  transform: translateY(-2px);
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
</style>
