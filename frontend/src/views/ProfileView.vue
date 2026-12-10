<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { keyApi } from '@/api'
import { loadCharts, type EChartsInstance } from '@/utils/chartLoader'
import type { ApiKeyVO, KeyUsageVO, LlmCatalogVO, LlmModelVO, LlmProviderVO } from '@/types'

/* ---------------- BYOK Key 管理 ---------------- */
const CUSTOM_PROVIDER: LlmProviderVO = {
  id: 'custom',
  name: '自定义（OpenAI 兼容）',
  baseUrl: '',
  models: [],
}
// 目录接口失败时的兜底，仅保证平台下拉可用
const FALLBACK_PROVIDERS: LlmProviderVO[] = [
  { id: 'deepseek', name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/v1', models: [] },
  { id: 'bailian', name: '阿里云百炼', baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1', models: [] },
  { id: 'moonshot', name: 'Moonshot AI', baseUrl: 'https://api.moonshot.cn/v1', models: [] },
  { id: 'zhipu', name: '智谱 GLM', baseUrl: 'https://open.bigmodel.cn/api/paas/v4', models: [] },
  { id: 'openai', name: 'OpenAI', baseUrl: 'https://api.openai.com/v1', models: [] },
  { id: 'siliconflow', name: '硅基流动', baseUrl: 'https://api.siliconflow.cn/v1', models: [] },
]
const catalog = ref<LlmCatalogVO | null>(null)
const keys = ref<ApiKeyVO[]>([])
const keysLoading = ref(false)
const keyDialog = ref(false)
const editingId = ref<number | null>(null)
const keySaving = ref(false)
const keyForm = reactive({
  provider: 'deepseek',
  label: '',
  apiKey: '',
  baseUrl: '',
  modelName: '',
  isDefault: false,
})

const providers = computed<LlmProviderVO[]>(() => {
  const list = catalog.value?.providers?.length ? catalog.value.providers : FALLBACK_PROVIDERS
  return [...list, CUSTOM_PROVIDER]
})
// 编辑历史 Key 时，provider 可能已从目录移除，仍需展示原值
const providerOptions = computed<LlmProviderVO[]>(() => {
  if (keyForm.provider && !providers.value.some((p) => p.id === keyForm.provider)) {
    return [...providers.value, { id: keyForm.provider, name: keyForm.provider, baseUrl: '', models: [] }]
  }
  return providers.value
})
const currentProvider = computed(() => providers.value.find((p) => p.id === keyForm.provider) || null)
const currentModels = computed<LlmModelVO[]>(() => currentProvider.value?.models || [])
const isCustom = computed(() => keyForm.provider === 'custom')
const selectedModel = computed(() => {
  const value = keyForm.modelName.trim().toLowerCase()
  if (!value) return null
  return (
    currentModels.value.find(
      (m) => m.id.toLowerCase() === value || (m.aliases || []).some((a) => a.toLowerCase() === value),
    ) || null
  )
})

function defaultModelOf(provider: LlmProviderVO | null): string {
  if (!provider?.models?.length) return ''
  return provider.models.find((m) => m.recommended)?.id || provider.models[0].id
}

function priceText(model: LlmModelVO): string {
  if (model.inputPricePerM == null && model.outputPricePerM == null) return ''
  return `¥${model.inputPricePerM ?? 0} / ¥${model.outputPricePerM ?? 0} 每百万 token`
}

function onProviderChange(value: string) {
  const provider = providers.value.find((p) => p.id === value)
  if (!provider) return
  if (value === CUSTOM_PROVIDER.id) {
    keyForm.baseUrl = ''
    keyForm.modelName = ''
    return
  }
  keyForm.baseUrl = provider.baseUrl || ''
  keyForm.modelName = defaultModelOf(provider)
}

async function loadCatalog() {
  try {
    catalog.value = await keyApi.catalog()
  } catch {
    /* 兜底目录已生效，拦截器会提示一次 */
  }
}

async function loadKeys() {
  keysLoading.value = true
  try {
    // 固定按创建顺序展示，是否默认只影响标签，不改变行顺序（与简历管理一致）
    keys.value = await keyApi.list()
  } catch {
    /* 拦截器已提示 */
  } finally {
    keysLoading.value = false
  }
}

function openCreate() {
  editingId.value = null
  const first = providers.value.find((p) => p.id !== CUSTOM_PROVIDER.id) || providers.value[0]
  Object.assign(keyForm, {
    provider: first?.id || 'deepseek',
    label: '',
    apiKey: '',
    baseUrl: first?.baseUrl || '',
    modelName: defaultModelOf(first),
    // 当前没有「默认且可用」的 Key 时，新建的 Key 直接作为默认，避免 AI 功能被锁死
    isDefault: !keys.value.some((k) => k.isDefault && k.status === 1),
  })
  keyDialog.value = true
}

function openKeyEdit(row: ApiKeyVO) {
  editingId.value = row.id
  Object.assign(keyForm, {
    provider: row.provider,
    label: row.label || '',
    apiKey: '',
    baseUrl: row.baseUrl || '',
    modelName: row.modelName || '',
    isDefault: row.isDefault,
  })
  keyDialog.value = true
}

async function saveKey() {
  keySaving.value = true
  try {
    if (editingId.value == null) {
      await keyApi.create({
        provider: keyForm.provider,
        label: keyForm.label || undefined,
        apiKey: keyForm.apiKey,
        baseUrl: keyForm.baseUrl || undefined,
        modelName: keyForm.modelName.trim() || undefined,
        isDefault: keyForm.isDefault,
      })
      ElMessage.success('Key 已添加')
    } else {
      await keyApi.update(editingId.value, {
        label: keyForm.label || undefined,
        apiKey: keyForm.apiKey || undefined,
        baseUrl: keyForm.baseUrl || undefined,
        modelName: keyForm.modelName.trim() || undefined,
        isDefault: keyForm.isDefault,
      })
      ElMessage.success('Key 已更新')
    }
    keyDialog.value = false
    await loadKeys()
  } catch {
    /* 拦截器已提示 */
  } finally {
    keySaving.value = false
  }
}

async function removeKey(row: ApiKeyVO) {
  try {
    await ElMessageBox.confirm(`确认删除 Key「${row.label || row.maskedKey}」？删除后无法恢复。`, '删除 Key')
  } catch {
    return
  }
  try {
    await keyApi.remove(row.id)
    ElMessage.success('已删除')
    loadKeys()
  } catch {
    /* 拦截器已提示 */
  }
}

const testingId = ref<number | null>(null)
async function testKey(row: ApiKeyVO) {
  testingId.value = row.id
  try {
    const r = await keyApi.test(row.id)
    if (r.ok) {
      ElMessage.success(`连通成功，延迟 ${r.latencyMs}ms`)
    } else {
      ElMessage.error(`连通失败：${r.error || '未知原因'}`)
    }
    loadKeys()
  } catch {
    /* 拦截器已提示 */
  } finally {
    testingId.value = null
  }
}

const settingDefaultId = ref<number | null>(null)
/** 快捷设为默认：后端会自动清除其他默认标记 */
async function setDefaultKey(row: ApiKeyVO) {
  if (row.isDefault || row.status !== 1 || settingDefaultId.value != null) return
  settingDefaultId.value = row.id
  try {
    await keyApi.update(row.id, { isDefault: true })
    ElMessage.success('已设为默认 Key')
    await loadKeys()
  } catch {
    /* 拦截器已提示 */
  } finally {
    settingDefaultId.value = null
  }
}

/* ---------------- 用量统计 ---------------- */
const usage = ref<KeyUsageVO | null>(null)
const usageLoading = ref(false)
const usageChartEl = ref<HTMLDivElement>()
let usageChart: EChartsInstance | null = null

type DailyUsage = KeyUsageVO['daily'][number]

/** 补齐最近 30 天，缺失日期补 0，保证曲线连续 */
function last30Days(daily: DailyUsage[]) {
  const byDate = new Map(daily.map((item) => [item.statDate, item]))
  const today = new Date()
  const days: { label: string; calls: number; tokenIn: number; tokenOut: number }[] = []
  for (let i = 29; i >= 0; i--) {
    const date = new Date(today.getFullYear(), today.getMonth(), today.getDate() - i)
    const full = `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
    const item = byDate.get(full)
    days.push({
      label: full.slice(5),
      calls: item?.callCount ?? 0,
      tokenIn: item?.tokenIn ?? 0,
      tokenOut: item?.tokenOut ?? 0,
    })
  }
  return days
}

async function renderUsageChart() {
  const daily = usage.value?.daily || []
  if (!usageChartEl.value || !daily.length) {
    usageChart?.dispose()
    usageChart = null
    return
  }
  try {
    // 有数据时才加载图表资源；无用量记录不会拉取 echarts
    const echarts = await loadCharts()
    const rows = usage.value?.daily || []
    if (!usageChartEl.value || !rows.length) return
    usageChart = usageChart || echarts.init(usageChartEl.value)
    const days = last30Days(rows)
    usageChart.setOption(
    {
      grid: { left: 46, right: 58, top: 42, bottom: 26 },
      tooltip: { trigger: 'axis' },
      legend: {
        top: 0,
        data: ['调用次数', '输入 tokens', '输出 tokens'],
        textStyle: { color: '#52605a', fontSize: 12 },
      },
      xAxis: {
        type: 'category',
        boundaryGap: false,
        data: days.map((d) => d.label),
        axisLine: { lineStyle: { color: '#cfd8d2' } },
        axisLabel: { color: '#7a8880', fontSize: 11 },
      },
      yAxis: [
        {
          type: 'value',
          name: '次数',
          minInterval: 1,
          axisLabel: { color: '#7a8880' },
          splitLine: { lineStyle: { color: '#eef2ef' } },
        },
        {
          type: 'value',
          name: 'tokens',
          axisLabel: { color: '#7a8880' },
          splitLine: { show: false },
        },
      ],
      series: [
        {
          name: '调用次数',
          type: 'line',
          smooth: true,
          symbolSize: 5,
          data: days.map((d) => d.calls),
          lineStyle: { width: 2, color: '#00a870' },
          itemStyle: { color: '#00a870' },
          areaStyle: { opacity: 0.08, color: '#00a870' },
        },
        {
          name: '输入 tokens',
          type: 'line',
          smooth: true,
          yAxisIndex: 1,
          symbol: 'none',
          data: days.map((d) => d.tokenIn),
          lineStyle: { width: 1.5, color: '#5b8ff9' },
          itemStyle: { color: '#5b8ff9' },
        },
        {
          name: '输出 tokens',
          type: 'line',
          smooth: true,
          yAxisIndex: 1,
          symbol: 'none',
          data: days.map((d) => d.tokenOut),
          lineStyle: { width: 1.5, color: '#f6bd16' },
          itemStyle: { color: '#f6bd16' },
        },
      ],
    },
    true,
  )
  } catch {
    /* 图表资源加载失败不影响 Key 管理与用量数据 */
    usageChart?.dispose()
    usageChart = null
  }
}

async function loadUsage() {
  usageLoading.value = true
  try {
    usage.value = await keyApi.usage(30)
    await nextTick()
    await renderUsageChart()
  } catch {
    /* 拦截器已提示 */
  } finally {
    usageLoading.value = false
  }
}

function onResize() {
  usageChart?.resize()
}

function providerLabel(p: string) {
  return providers.value.find((x) => x.id === p)?.name || p
}

function fmt(t: string | null) {
  return t ? t.replace('T', ' ').slice(0, 16) : '-'
}

onMounted(() => {
  loadCatalog()
  loadKeys()
  loadUsage()
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  usageChart?.dispose()
  usageChart = null
})
</script>

<template>
  <div class="page">
    <!-- 页头 -->
    <div class="page-hero">
      <div>
        <h1 class="page-title">模型配置</h1>
        <p class="page-desc">选择服务商与模型，支持自定义 OpenAI 兼容接口</p>
      </div>
    </div>

    <!-- BYOK Key 管理 -->
    <div class="card block">
      <div class="card-head">
        <b>API Key 管理</b>
        <el-button type="primary" size="default" data-testid="add-key" @click="openCreate">+ 添加 Key</el-button>
      </div>
      <div class="byok-note">
        <span class="note-icon">🔑</span>
        <div>
          <p>面试 AI 与简答评分均通过你的 Key 调用；密钥 AES 加密存储，界面仅展示脱敏形式。设为默认的 Key 将在面试中使用。</p>
        </div>
      </div>
      <el-table :data="keys" v-loading="keysLoading" data-testid="key-table">
        <el-table-column label="标签" min-width="120">
          <template #default="{ row }">{{ row.label || '-' }}</template>
        </el-table-column>
        <el-table-column label="平台" width="140">
          <template #default="{ row }">{{ providerLabel(row.provider) }}</template>
        </el-table-column>
        <el-table-column label="密钥" prop="maskedKey" min-width="150">
          <template #default="{ row }">
            <code class="key-code">{{ row.maskedKey }}</code>
          </template>
        </el-table-column>
        <el-table-column label="模型" prop="modelName" min-width="140">
          <template #default="{ row }">{{ row.modelName || '-' }}</template>
        </el-table-column>
        <el-table-column label="默认" width="80">
          <template #default="{ row }">
            <el-tag v-if="row.isDefault" size="small" type="success" effect="dark" round>默认</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="row.status === 1 ? 'success' : 'danger'" size="small" effect="plain" round>
              {{ row.status === 1 ? '可用' : '失效' }}
            </el-tag>
            <div v-if="row.lastTestAt" class="test-at">测于 {{ fmt(row.lastTestAt) }}</div>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="270">
          <template #default="{ row }">
            <el-button size="small" type="primary" link :loading="testingId === row.id" @click="testKey(row as ApiKeyVO)"
              >测试</el-button
            >
            <el-button
              v-if="!row.isDefault && row.status === 1"
              size="small"
              type="primary"
              link
              :loading="settingDefaultId === row.id"
              @click="setDefaultKey(row as ApiKeyVO)"
              >设为默认</el-button
            >
            <el-button size="small" link @click="openKeyEdit(row as ApiKeyVO)">编辑</el-button>
            <el-button size="small" type="danger" link @click="removeKey(row as ApiKeyVO)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="还没有添加 Key，添加后即可使用 AI 面试与评分" :image-size="80" />
        </template>
      </el-table>
    </div>

    <!-- 用量统计 -->
    <div class="card block">
      <div class="card-head"><b>近 30 天用量统计</b></div>
      <div v-if="usage?.daily?.length" ref="usageChartEl" class="usage-chart" data-testid="usage-chart" />
      <el-empty v-else-if="!usageLoading" description="近 30 天暂无调用" :image-size="70" />
      <template v-if="usage?.byKey?.length">
        <div class="sub-title">按 Key 汇总</div>
        <el-table :data="usage.byKey" v-loading="usageLoading" class="usage-table">
          <el-table-column label="Key" min-width="140">
            <template #default="{ row }">{{ row.label || row.keyId }}</template>
          </el-table-column>
          <el-table-column label="平台" width="140">
            <template #default="{ row }">{{ providerLabel(row.provider) }}</template>
          </el-table-column>
          <el-table-column label="调用次数" prop="callCount" width="110" align="center" />
          <el-table-column label="输入 tokens" prop="tokenIn" width="120" align="center" />
          <el-table-column label="输出 tokens" prop="tokenOut" width="120" align="center" />
        </el-table>
      </template>
    </div>

    <!-- 添加/编辑 Key -->
    <el-dialog v-model="keyDialog" :title="editingId == null ? '添加 API Key' : '编辑 API Key'" width="480px">
      <el-form label-width="90px">
        <el-form-item label="平台">
          <el-select
            v-model="keyForm.provider"
            style="width: 240px"
            :disabled="editingId != null"
            @change="onProviderChange"
          >
            <el-option v-for="p in providerOptions" :key="p.id" :value="p.id" :label="p.name" />
          </el-select>
        </el-form-item>
        <el-form-item label="标签">
          <el-input v-model="keyForm.label" placeholder="如 我的 DeepSeek" maxlength="64" />
        </el-form-item>
        <el-form-item label="API Key">
          <el-input
            v-model="keyForm.apiKey"
            :placeholder="editingId == null ? 'sk-...' : '留空则不修改'"
            show-password
          />
        </el-form-item>
        <el-form-item label="Base URL">
          <el-input
            v-model="keyForm.baseUrl"
            :placeholder="isCustom
              ? '必填，OpenAI 兼容 base URL'
              : (currentProvider?.baseUrl ? `留空使用 ${currentProvider.baseUrl}` : 'OpenAI 兼容地址')"
          />
        </el-form-item>
        <el-form-item label="模型">
          <el-input v-model="keyForm.modelName" maxlength="64" placeholder="直接填写模型名，如 deepseek-chat" />
          <div class="tip model-tip">
            <template v-if="selectedModel">{{ priceText(selectedModel) }}</template>
            <template v-else-if="isCustom">自定义接口必须填写模型名</template>
          </div>
        </el-form-item>
        <el-form-item label="设为默认">
          <el-switch v-model="keyForm.isDefault" />
          <span class="tip">面试与评分将默认使用该 Key</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="keyDialog = false">取消</el-button>
        <el-button type="primary" :loading="keySaving" data-testid="save-key" @click="saveKey">保存</el-button>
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

/* ---------- 卡片 ---------- */
.card {
  background: var(--ci-surface);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius);
  padding: 22px 24px;
}
.block {
  margin-bottom: 16px;
}
.card-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}
.card-head b {
  font-size: 15px;
  color: var(--ci-text);
}

/* ---------- BYOK 说明 ---------- */
.byok-note {
  display: flex;
  gap: 14px;
  padding: 14px 16px;
  margin-bottom: 16px;
  border-radius: var(--ci-radius-sm);
  background: rgba(56, 189, 248, 0.06);
  border: 1px solid rgba(56, 189, 248, 0.18);
}
.note-icon {
  font-size: 20px;
  line-height: 1.4;
}
.byok-note b {
  display: block;
  font-size: 13.5px;
  color: var(--ci-text);
  margin-bottom: 4px;
}
.byok-note p {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ci-text-2);
}

.key-code {
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 12.5px;
  color: var(--ci-text-3);
  background: rgba(148, 163, 184, 0.08);
  padding: 2px 8px;
  border-radius: 6px;
}

.test-at {
  color: var(--ci-text-3);
  font-size: 11px;
  margin-top: 3px;
}
.tip {
  margin-left: 10px;
  color: var(--ci-text-3);
  font-size: 12px;
}

.model-tip {
  display: block;
  margin: 4px 0 0;
  line-height: 1.5;
}
.usage-chart {
  width: 100%;
  height: 300px;
  margin: 4px 0 8px;
}

.sub-title {
  margin: 16px 0 10px;
  font-weight: 600;
  font-size: 14px;
  color: var(--ci-text);
}
</style>
