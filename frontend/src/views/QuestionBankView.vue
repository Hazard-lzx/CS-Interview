<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter, type LocationQuery } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { kpApi, questionApi, wrongBookApi } from '@/api'
import { POSITION_OPTIONS } from '@/constants/position'
import type {
  KnowledgePointTreeNode,
  PageResult,
  QuestionListVO,
  TagType,
  WrongBookVO,
} from '@/types'

const router = useRouter()
const route = useRoute()

const TYPE_LABEL: Record<number, string> = { 1: '选择', 2: '简答', 3: '算法' }
const TYPE_TAG: Record<number, TagType> = { 1: 'primary', 2: 'success', 3: 'warning' }
const DIFF_LABEL: Record<number, string> = { 1: '简单', 2: '中等', 3: '困难' }
const DIFF_TAG: Record<number, string> = { 1: 'success', 2: 'warning', 3: 'danger' }

type TabName = 'bank' | 'wrong'
const tab = ref<TabName>('bank')

/* ---------------- 题库 ---------------- */
const list = ref<PageResult<QuestionListVO>>({ total: 0, records: [] })
const loading = ref(false)
const pageNum = ref(1)
const pageSize = 15
const query = reactive({
  type: undefined as number | undefined,
  difficulty: undefined as number | undefined,
  keyword: '',
  positionType: '',
  kpId: undefined as number | undefined,
})
const kpLabel = ref('')
const kpTree = ref<KnowledgePointTreeNode[]>([])
/** 关键词输入防抖计时器 */
let keywordTimer: ReturnType<typeof setTimeout> | null = null
/** 题库请求序号：快速改筛选时丢弃晚到的旧响应 */
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  loading.value = true
  try {
    const result = await questionApi.search({ pageNum: pageNum.value, pageSize, ...query })
    if (seq !== loadSeq) return
    list.value = result
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function search() {
  if (keywordTimer) {
    clearTimeout(keywordTimer)
    keywordTimer = null
  }
  pageNum.value = 1
  syncUrl()
  load()
}

/** 关键词输入防抖：与其他筛选项一致，改完即生效 */
function onKeywordInput() {
  if (keywordTimer) clearTimeout(keywordTimer)
  keywordTimer = setTimeout(() => {
    keywordTimer = null
    search()
  }, 350)
}

function onKeywordEnter() {
  if (keywordTimer) {
    clearTimeout(keywordTimer)
    keywordTimer = null
  }
  search()
}

function open(row: QuestionListVO) {
  router.push({ path: `/practice/${row.id}`, query: questionQuery() })
}

function openWrong(row: WrongBookVO) {
  router.push({ path: `/practice/${row.questionId}`, query: questionQuery() })
}

/** 题目页继承当前岗位/难度/知识点筛选，供“随机下一题”使用 */
function questionQuery(): Record<string, string> {
  const q: Record<string, string> = {}
  if (query.positionType) q.positionType = query.positionType
  // 错题本没有难度筛选，避免把题库残留的难度带到下一题
  if (tab.value === 'bank' && query.difficulty != null) q.difficulty = String(query.difficulty)
  if (query.kpId != null) {
    q.kpId = String(query.kpId)
    if (kpLabel.value) q.kpName = kpLabel.value
  }
  return q
}

/** 重置题库全部筛选条件 */
function resetBankFilters() {
  query.type = undefined
  query.difficulty = undefined
  query.keyword = ''
  query.positionType = ''
  query.kpId = undefined
  kpLabel.value = ''
  kpTree.value = []
  search()
}

/* ---------------- 错题本 ---------------- */
const wrong = ref<PageResult<WrongBookVO>>({ total: 0, records: [] })
const wrongLoading = ref(false)
const wrongPage = ref(1)
let wrongLoadSeq = 0
const wrongQuery = reactive({
  status: 1 as number | undefined,
  errorTag: '',
})

async function loadWrong() {
  const seq = ++wrongLoadSeq
  wrongLoading.value = true
  try {
    const result = await wrongBookApi.page({
      pageNum: wrongPage.value,
      pageSize,
      status: wrongQuery.status,
      errorTag: wrongQuery.errorTag || undefined,
      kpId: query.kpId,
      // 没有 kpId 时按知识点名称兜底过滤，避免 chip 点击空操作
      kpName: query.kpId == null ? kpLabel.value || undefined : undefined,
    })
    if (seq !== wrongLoadSeq) return
    wrong.value = result
  } catch {
    /* 拦截器已提示 */
  } finally {
    if (seq === wrongLoadSeq) wrongLoading.value = false
  }
}

function searchWrong() {
  wrongPage.value = 1
  syncUrl()
  loadWrong()
}

async function markMastered(row: WrongBookVO) {
  try {
    await ElMessageBox.confirm(`确认将「${row.questionTitle}」标记为已掌握？`, '复习打卡')
  } catch {
    return
  }
  try {
    await wrongBookApi.review(row.id, true)
    ElMessage.success('已标记为已掌握')
    loadWrong()
  } catch {
    /* 拦截器已提示 */
  }
}

function fmt(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

function onTab(name: TabName) {
  tab.value = name
  syncUrl()
  if (name === 'wrong') {
    wrongPage.value = 1
    loadWrong()
  } else {
    pageNum.value = 1
    load()
  }
}

/* ---------------- 深链 / 筛选联动 ---------------- */
function str(v: unknown): string {
  return typeof v === 'string' ? v : ''
}

function num(v: unknown): number | undefined {
  if (typeof v !== 'string' || v === '') return undefined
  const n = Number(v)
  return Number.isFinite(n) ? n : undefined
}

function applyRouteQuery(q: LocationQuery) {
  tab.value = q.tab === 'wrong' ? 'wrong' : 'bank'
  query.type = num(q.type)
  query.difficulty = num(q.difficulty)
  query.keyword = str(q.keyword)
  query.positionType = str(q.positionType)
  query.kpId = num(q.kpId)
  kpLabel.value = str(q.kpName)
  wrongQuery.status = q.status !== undefined ? num(q.status) : 1
  wrongQuery.errorTag = str(q.errorTag)
  const page = Math.max(1, num(q.page) ?? 1)
  pageNum.value = page
  wrongPage.value = page
}

function activePage(): number {
  return tab.value === 'bank' ? pageNum.value : wrongPage.value
}

function stateKey(): string {
  const base = [tab.value, query.positionType, query.kpId ?? null, activePage()]
  if (tab.value === 'bank') {
    return JSON.stringify([...base, query.type ?? null, query.difficulty ?? null, query.keyword])
  }
  return JSON.stringify([...base, wrongQuery.status ?? 1, wrongQuery.errorTag])
}

function routeQueryKey(q: LocationQuery): string {
  const tabName: TabName = q.tab === 'wrong' ? 'wrong' : 'bank'
  const base = [tabName, str(q.positionType), num(q.kpId) ?? null, Math.max(1, num(q.page) ?? 1)]
  if (tabName === 'bank') {
    return JSON.stringify([...base, num(q.type) ?? null, num(q.difficulty) ?? null, str(q.keyword)])
  }
  return JSON.stringify([
    ...base,
    q.status !== undefined ? num(q.status) ?? 1 : 1,
    str(q.errorTag),
  ])
}

let lastQueryKey = ''

function buildQuery(): Record<string, string> {
  const q: Record<string, string> = { tab: tab.value }
  if (query.positionType) q.positionType = query.positionType
  if (query.kpId != null) q.kpId = String(query.kpId)
  if (kpLabel.value) q.kpName = kpLabel.value
  if (activePage() > 1) q.page = String(activePage())
  if (tab.value === 'bank') {
    if (query.type != null) q.type = String(query.type)
    if (query.difficulty != null) q.difficulty = String(query.difficulty)
    if (query.keyword) q.keyword = query.keyword
  } else {
    if (wrongQuery.status != null) q.status = String(wrongQuery.status)
    if (wrongQuery.errorTag) q.errorTag = wrongQuery.errorTag
  }
  return q
}

function syncUrl() {
  lastQueryKey = stateKey()
  router.replace({ path: '/practice', query: buildQuery() })
}

function findKpName(nodes: KnowledgePointTreeNode[], id: number): string {
  for (const n of nodes) {
    if (n.id === id) return n.name
    const child = findKpName(n.children || [], id)
    if (child) return child
  }
  return ''
}

async function loadKpTree() {
  if (!query.positionType) {
    kpTree.value = []
    return
  }
  try {
    kpTree.value = await kpApi.tree(query.positionType)
    if (query.kpId != null && !kpLabel.value) {
      kpLabel.value = findKpName(kpTree.value, query.kpId)
    }
  } catch {
    kpTree.value = []
  }
}

function rowKpEntries(row: { kpNames?: string[] | null; kpIds?: number[] | null }) {
  const names = row.kpNames || []
  const ids = row.kpIds || []
  return names.map((name, i) => ({ id: ids[i], name }))
}

function filterByKp(id: number | undefined, name: string) {
  if (id != null) {
    query.kpId = id
    kpLabel.value = name
  } else {
    query.kpId = undefined
    query.keyword = name
  }
  search()
}

function filterWrongByKp(id: number | undefined, name: string) {
  query.kpId = id
  kpLabel.value = name
  searchWrong()
}

async function onPositionChange() {
  await loadKpTree()
  // 新岗位树不包含当前知识点时才清空，避免无谓丢掉深链筛选
  if (query.kpId != null && !findKpName(kpTree.value, query.kpId)) {
    query.kpId = undefined
    kpLabel.value = ''
  }
  if (tab.value === 'wrong') searchWrong()
  else search()
}

function onKpChange() {
  kpLabel.value = query.kpId != null ? findKpName(kpTree.value, query.kpId) : ''
  if (tab.value === 'wrong') searchWrong()
  else search()
}

function clearKp() {
  query.kpId = undefined
  kpLabel.value = ''
  if (tab.value === 'wrong') searchWrong()
  else search()
}

async function initData() {
  await loadKpTree()
  if (tab.value === 'wrong') {
    await loadWrong()
  } else {
    await load()
  }
}

function goPage(p: number) {
  pageNum.value = p
  syncUrl()
  load()
}

function goWrongPage(p: number) {
  wrongPage.value = p
  syncUrl()
  loadWrong()
}

applyRouteQuery(route.query)
lastQueryKey = routeQueryKey(route.query)

watch(
  () => route.query,
  (q) => {
    const key = routeQueryKey(q)
    if (key === lastQueryKey) return
    lastQueryKey = key
    applyRouteQuery(q)
    void initData()
  },
)

onMounted(initData)

onBeforeUnmount(() => {
  if (keywordTimer) clearTimeout(keywordTimer)
  keywordTimer = null
})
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
      <button class="seg" :class="{ on: tab === 'bank' }" @click="onTab('bank')">题库</button>
      <button class="seg" :class="{ on: tab === 'wrong' }" @click="onTab('wrong')">错题本</button>
    </div>

    <!-- 当前知识点筛选（无岗位树时也能看到深链落点） -->
    <div v-if="kpLabel" class="active-kp">
      <span class="active-kp-label">当前知识点</span>
      <el-tag closable type="success" effect="light" @close="clearKp">{{ kpLabel }}</el-tag>
    </div>

    <!-- 题库 -->
    <template v-if="tab === 'bank'">
      <div class="filters">
        <el-select
          v-model="query.positionType"
          placeholder="岗位"
          clearable
          size="large"
          style="width: 130px"
          @change="onPositionChange"
        >
          <el-option
            v-for="p in POSITION_OPTIONS"
            :key="p.value"
            :label="p.label"
            :value="p.value"
          />
        </el-select>
        <el-tree-select
          v-model="query.kpId"
          :data="kpTree"
          :props="{ label: 'name', children: 'children' }"
          node-key="id"
          check-strictly
          clearable
          filterable
          size="large"
          placeholder="知识点"
          style="width: 220px"
          :disabled="!query.positionType"
          @change="onKpChange"
        />
        <el-select v-model="query.type" placeholder="题型" clearable style="width: 130px" size="large" @change="search">
          <el-option label="选择题" :value="1" />
          <el-option label="简答题" :value="2" />
          <el-option label="算法题" :value="3" />
        </el-select>
        <el-select v-model="query.difficulty" placeholder="难度" clearable style="width: 130px" size="large" @change="search">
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
          @input="onKeywordInput"
          @keyup.enter="onKeywordEnter"
        >
          <template #prefix>
            <svg viewBox="0 0 24 24" width="15" height="15" fill="none">
              <circle cx="11" cy="11" r="7" stroke="currentColor" stroke-width="2" />
              <path d="M20 20l-3.5-3.5" stroke="currentColor" stroke-width="2" stroke-linecap="round" />
            </svg>
          </template>
        </el-input>
        <el-button type="primary" size="large" data-testid="search-btn" @click="search">搜索</el-button>
        <el-button plain size="large" @click="resetBankFilters">重置筛选</el-button>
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
              <el-tag :type="TYPE_TAG[row.type]" size="small" effect="plain">{{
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
                <span
                  v-for="kp in rowKpEntries(row).slice(0, 3)"
                  :key="`${kp.id}-${kp.name}`"
                  class="kp kp-link"
                  @click.stop="filterByKp(kp.id, kp.name)"
                  >{{ kp.name }}</span
                >
                <span v-if="rowKpEntries(row).length > 3" class="kp more"
                  >+{{ rowKpEntries(row).length - 3 }}</span
                >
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
        @current-change="goPage"
      />
    </template>

    <!-- 错题本 -->
    <template v-else>
      <div class="filters">
        <el-select
          v-model="query.positionType"
          placeholder="岗位"
          clearable
          size="large"
          style="width: 130px"
          @change="onPositionChange"
        >
          <el-option
            v-for="p in POSITION_OPTIONS"
            :key="p.value"
            :label="p.label"
            :value="p.value"
          />
        </el-select>
        <el-tree-select
          v-model="query.kpId"
          :data="kpTree"
          :props="{ label: 'name', children: 'children' }"
          node-key="id"
          check-strictly
          clearable
          filterable
          size="large"
          placeholder="知识点"
          style="width: 220px"
          :disabled="!query.positionType"
          @change="onKpChange"
        />
        <el-select
          v-model="wrongQuery.status"
          placeholder="状态"
          size="large"
          style="width: 130px"
          @change="searchWrong"
        >
          <el-option label="待消灭" :value="1" />
          <el-option label="已掌握" :value="0" />
        </el-select>
        <el-input
          v-model="wrongQuery.errorTag"
          placeholder="弱点标签"
          clearable
          size="large"
          style="width: 180px"
          @keyup.enter="searchWrong"
          @clear="searchWrong"
        />
        <el-button type="primary" size="large" @click="searchWrong">筛选</el-button>
      </div>
      <div class="table-card">
        <el-table :data="wrong.records" v-loading="wrongLoading">
          <el-table-column label="题目标题" min-width="300">
            <template #default="{ row }">
              <el-button link type="primary" @click="openWrong(row as WrongBookVO)">{{
                row.questionTitle
              }}</el-button>
            </template>
          </el-table-column>
          <el-table-column label="题型" width="90">
            <template #default="{ row }">
              <el-tag :type="TYPE_TAG[row.type]" size="small" effect="plain">{{ TYPE_LABEL[row.type] }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="知识点" min-width="200">
            <template #default="{ row }">
              <div class="kp-wrap">
                <span
                  v-for="kp in rowKpEntries(row).slice(0, 3)"
                  :key="`${kp.id}-${kp.name}`"
                  class="kp kp-link"
                  @click.stop="filterWrongByKp(kp.id, kp.name)"
                  >{{ kp.name }}</span
                >
                <span v-if="rowKpEntries(row).length > 3" class="kp more"
                  >+{{ rowKpEntries(row).length - 3 }}</span
                >
              </div>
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
              <el-button size="small" type="primary" link @click="openWrong(row as WrongBookVO)">去重做</el-button>
              <el-button size="small" type="success" link @click="markMastered(row as WrongBookVO)">已掌握</el-button>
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
        @current-change="goWrongPage"
      />
    </template>
  </div>
</template>

<style scoped>
.page {
  max-width: var(--ci-page-max);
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
.active-kp {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: -4px 0 14px;
}
.active-kp-label {
  font-size: 13px;
  color: var(--ci-text-3);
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
.kp-link {
  cursor: pointer;
  transition: all 0.18s ease;
}
.kp-link:hover {
  color: var(--ci-primary-strong);
  background: var(--ci-primary-soft);
  border-color: rgba(0, 168, 112, 0.45);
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
