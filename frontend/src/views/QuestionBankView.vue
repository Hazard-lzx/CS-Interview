<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { questionApi, wrongBookApi } from '@/api'
import type { PageResult, QuestionListVO, WrongBookVO } from '@/types'

const router = useRouter()

const TYPE_LABEL: Record<number, string> = { 1: '选择', 2: '简答', 3: '算法' }
const TYPE_TAG: Record<number, string> = { 1: '', 2: 'success', 3: 'warning' }
const DIFF_LABEL: Record<number, string> = { 1: '简单', 2: '中等', 3: '困难' }
const DIFF_TAG: Record<number, string> = { 1: 'success', 2: 'warning', 3: 'danger' }

/* ---------------- 题库 ---------------- */
const tab = ref('bank')
const list = ref<PageResult<QuestionListVO>>({ total: 0, records: [] })
const loading = ref(false)
const pageNum = ref(1)
const pageSize = 15
const query = reactive({ type: undefined as number | undefined, difficulty: undefined as number | undefined, keyword: '' })

async function load() {
  loading.value = true
  try {
    list.value = await questionApi.search({ pageNum: pageNum.value, pageSize, ...query })
  } catch {
    /* 拦截器已提示 */
  } finally {
    loading.value = false
  }
}

function search() {
  pageNum.value = 1
  load()
}

function open(row: QuestionListVO) {
  router.push(`/practice/${row.id}`)
}

/* ---------------- 错题本 ---------------- */
const wrong = ref<PageResult<WrongBookVO>>({ total: 0, records: [] })
const wrongLoading = ref(false)
const wrongPage = ref(1)

async function loadWrong() {
  wrongLoading.value = true
  try {
    wrong.value = await wrongBookApi.page({ pageNum: wrongPage.value, pageSize, status: 1 })
  } catch {
    /* 拦截器已提示 */
  } finally {
    wrongLoading.value = false
  }
}

async function markMastered(row: WrongBookVO) {
  await ElMessageBox.confirm(`确认将「${row.questionTitle}」标记为已掌握？`, '复习打卡')
  await wrongBookApi.review(row.id, true)
  ElMessage.success('已标记为已掌握')
  loadWrong()
}

function fmt(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

function onTab(name: string | number) {
  if (name === 'wrong') loadWrong()
}

onMounted(load)
</script>

<template>
  <div class="page">
    <!-- 页头 -->
    <div class="page-hero">
      <div>
        <h1 class="page-title">刷题</h1>
        <p class="page-desc">选择 · 简答 AI 评分 · 算法真实判题，错题自动收录错题本</p>
      </div>
    </div>

    <!-- 分段切换 -->
    <div class="seg-switch">
      <button class="seg" :class="{ on: tab === 'bank' }" @click="tab = 'bank'; onTab('bank')">题库</button>
      <button class="seg" :class="{ on: tab === 'wrong' }" @click="tab = 'wrong'; onTab('wrong')">错题本</button>
    </div>

    <!-- 题库 -->
    <template v-if="tab === 'bank'">
      <div class="filters">
        <el-select v-model="query.type" placeholder="题型" clearable style="width: 130px" size="large">
          <el-option label="选择题" :value="1" />
          <el-option label="简答题" :value="2" />
          <el-option label="算法题" :value="3" />
        </el-select>
        <el-select v-model="query.difficulty" placeholder="难度" clearable style="width: 130px" size="large">
          <el-option label="简单" :value="1" />
          <el-option label="中等" :value="2" />
          <el-option label="困难" :value="3" />
        </el-select>
        <el-input
          v-model="query.keyword"
          placeholder="搜索题干 / 知识点…"
          clearable
          size="large"
          style="width: 280px"
          @keyup.enter="search"
        >
          <template #prefix>
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none">
              <circle cx="11" cy="11" r="7" stroke="currentColor" stroke-width="2" />
              <path d="M20 20l-3.5-3.5" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
            </svg>
          </template>
        </el-input>
        <el-button type="primary" size="large" data-testid="search-btn" @click="search">搜索</el-button>
      </div>

      <div class="table-card">
        <el-table
          :data="list.records"
          v-loading="loading"
          data-testid="question-table"
          @row-click="open"
        >
          <el-table-column label="#" prop="id" width="80">
            <template #default="{ row }">
              <span class="qid">{{ row.id }}</span>
            </template>
          </el-table-column>
          <el-table-column label="题型" width="90">
            <template #default="{ row }">
              <el-tag :type="(TYPE_TAG[row.type] as any)" size="small" effect="plain">{{
                TYPE_LABEL[row.type]
              }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="题目标题" min-width="300">
            <template #default="{ row }">
              <span class="title-link">{{ row.title }}</span>
            </template>
          </el-table-column>
          <el-table-column label="难度" width="90">
            <template #default="{ row }">
              <span class="diff" :data-d="row.difficulty">{{ DIFF_LABEL[row.difficulty] }}</span>
            </template>
          </el-table-column>
          <el-table-column label="知识点" min-width="220">
            <template #default="{ row }">
              <div class="kp-wrap">
                <span v-for="kp in ([...new Set(row.kpNames || [])] as string[]).slice(0, 3)" :key="kp" class="kp">{{ kp }}</span>
                <span v-if="(row.kpNames || []).length > 3" class="kp more">+{{ row.kpNames.length - 3 }}</span>
              </div>
            </template>
          </el-table-column>
          <template #empty>
            <el-empty description="没有找到匹配的题目，换个条件试试" :image-size="90" />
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
    </template>

    <!-- 错题本 -->
    <template v-else>
      <div class="table-card">
        <el-table :data="wrong.records" v-loading="wrongLoading">
          <el-table-column label="题目标题" min-width="300">
            <template #default="{ row }">
              <el-button link type="primary" @click="router.push(`/practice/${row.questionId}`)">{{
                row.questionTitle
              }}</el-button>
            </template>
          </el-table-column>
          <el-table-column label="题型" width="90">
            <template #default="{ row }">
              <el-tag :type="(TYPE_TAG[row.type] as any)" size="small" effect="plain">{{ TYPE_LABEL[row.type] }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="错误次数" prop="wrongCount" width="100" align="center">
            <template #default="{ row }">
              <span class="wrong-count">{{ row.wrongCount }}</span>
            </template>
          </el-table-column>
          <el-table-column label="弱点标签" min-width="200">
            <template #default="{ row }">
              <div class="kp-wrap">
                <span v-for="t in (row.errorTags || []).slice(0, 3)" :key="t" class="kp bad">{{ t }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="最近错误" width="160">
            <template #default="{ row }">
              <span class="time">{{ fmt(row.lastWrongAt) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="170">
            <template #default="{ row }">
              <el-button size="small" type="primary" link @click="router.push(`/practice/${row.questionId}`)"
                >去重做</el-button
              >
              <el-button size="small" type="success" link @click="markMastered(row)">已掌握</el-button>
            </template>
          </el-table-column>
          <template #empty>
            <el-empty description="错题本是空的，保持下去" :image-size="90" />
          </template>
        </el-table>
      </div>
      <el-pagination
        class="pager"
        background
        layout="prev, pager, next, total"
        :total="wrong.total"
        :page-size="pageSize"
        :current-page="wrongPage"
        @current-change="(p: number) => { wrongPage = p; loadWrong() }"
      />
    </template>
  </div>
</template>

<style scoped>
.page {
  max-width: 1120px;
  margin: 0 auto;
  padding: 36px 24px 48px;
}

.page-hero {
  margin-bottom: 24px;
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

/* ---------- 分段切换 ---------- */
.seg-switch {
  display: inline-flex;
  gap: 4px;
  padding: 4px;
  border-radius: 12px;
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  margin-bottom: 20px;
}
.seg {
  padding: 8px 24px;
  border: none;
  border-radius: 9px;
  background: transparent;
  color: var(--ci-text-3);
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition: all 0.2s ease;
}
.seg:hover {
  color: var(--ci-text);
}
.seg.on {
  background: var(--ci-gradient);
  color: #fff;
  box-shadow: 0 2px 10px rgba(0, 168, 112, 0.35);
}

/* ---------- 筛选 ---------- */
.filters {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
  flex-wrap: wrap;
}

/* ---------- 表格 ---------- */
.table-card {
  border-radius: var(--ci-radius);
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  padding: 8px 20px 4px;
}
.qid {
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 13px;
  color: var(--ci-text-3);
}
.title-link {
  color: var(--ci-text);
  font-weight: 500;
  transition: color 0.2s ease;
}
:deep(.el-table__row:hover) .title-link {
  color: var(--ci-primary-strong);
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
.kp-wrap {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}
.kp {
  display: inline-block;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  color: var(--ci-text-2);
  background: rgba(148, 163, 184, 0.1);
  border: 1px solid rgba(148, 163, 184, 0.16);
}
.kp.more {
  color: var(--ci-text-3);
}
.kp.bad {
  color: var(--ci-danger);
  background: rgba(248, 113, 113, 0.08);
  border-color: rgba(248, 113, 113, 0.22);
}
.wrong-count {
  font-weight: 700;
  color: var(--ci-danger);
}
.time {
  font-size: 13px;
  color: var(--ci-text-3);
  font-variant-numeric: tabular-nums;
}
:deep(.el-table__row) {
  cursor: pointer;
}
.pager {
  margin-top: 18px;
  justify-content: flex-end;
}
</style>
