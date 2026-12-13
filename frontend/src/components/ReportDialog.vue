<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as echarts from 'echarts/core'
import { RadarChart } from 'echarts/charts'
import { RadarComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { InterviewReportVO } from '@/types'

// 按需注册：仅雷达图 + 提示框 + Canvas 渲染，避免整包 ECharts
echarts.use([RadarChart, RadarComponent, TooltipComponent, CanvasRenderer])

const props = defineProps<{ modelValue: boolean; report: InterviewReportVO | null; error?: string }>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void
  (e: 'retry'): void
}>()

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v),
})

const DIM_NAMES: Record<string, string> = {
  basics: '基础知识',
  depth: '深度理解',
  coding: '编码能力',
  expression: '表达能力',
}

const DETAIL_DIM_NAMES: Record<string, string> = {
  accuracy: '准确性',
  depth: '深度',
  clarity: '表达',
}

function dimensionSummary(dimensions?: Record<string, number>): string {
  if (!dimensions) return '未提供维度分'
  const parts = Object.keys(DETAIL_DIM_NAMES)
    .filter((key) => typeof dimensions[key] === 'number')
    .map((key) => `${DETAIL_DIM_NAMES[key]} ${Number(dimensions[key]).toFixed(1)}`)
  return parts.join(' · ') || '未提供维度分'
}

const chartEl = ref<HTMLDivElement>()
let chart: ReturnType<typeof echarts.init> | null = null

function renderRadar(report: InterviewReportVO) {
  if (!chartEl.value) return
  chart = chart || echarts.init(chartEl.value)
  const dims = report.dimensionScores || {}
  const measuredKeys = Object.keys(DIM_NAMES).filter((key) => key in dims)
  const keys = measuredKeys.length ? measuredKeys : Object.keys(DIM_NAMES)
  chart.setOption({
    radar: {
      indicator: keys.map((k) => ({ name: DIM_NAMES[k], max: 100 })),
      radius: '62%',
      axisName: { color: '#52605a', fontSize: 12 },
      splitLine: { lineStyle: { color: '#e4e9e5' } },
      splitArea: { areaStyle: { color: 'transparent' } },
      axisLine: { lineStyle: { color: '#cfd8d2' } },
    },
    series: [
      {
        type: 'radar',
        areaStyle: { opacity: 0.25, color: '#00a870' },
        lineStyle: { color: '#00a870', width: 2 },
        itemStyle: { color: '#00a870' },
        symbolSize: 5,
        data: [
          {
            value: keys.map((k) => dims[k] ?? 0),
            name: '四维评分',
          },
        ],
      },
    ],
  })
}

watch(
  () => [props.modelValue, props.report?.status] as const,
  async ([open, status]) => {
    if (open && props.report && status === 1) {
      await nextTick()
      renderRadar(props.report)
    }
  },
  { immediate: true },
)

function onResize() {
  chart?.resize()
}

onMounted(() => {
  window.addEventListener('resize', onResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', onResize)
  chart?.dispose()
  chart = null
})
</script>

<template>
  <el-dialog
    v-model="visible"
    title="面试报告"
    width="760px"
    :close-on-click-modal="false"
    data-testid="report-dialog"
  >
    <div v-if="error" class="failed">
      <el-alert type="error" :closable="false" title="报告获取失败" :description="error" />
      <p class="retry-hint">可点击下方重试，或关闭弹窗后重新点击「查看报告」</p>
      <el-button
        type="primary"
        class="retry-btn"
        data-testid="report-retry"
        @click="emit('retry')"
        >重新获取</el-button
      >
    </div>

    <div v-else-if="!report || report.status === 0" v-loading="true" class="generating" element-loading-text="报告生成中">
      <p>报告生成中，请稍候…（约 30-60 秒，将自动刷新）</p>
    </div>

    <div v-else-if="report.status === 2" class="failed">
      <el-alert type="error" :closable="false" title="报告生成失败" :description="report.summary ?? ''" />
      <p class="retry-hint">可点击下方重新获取；若仍失败，说明报告生成服务异常</p>
      <el-button
        type="primary"
        class="retry-btn"
        data-testid="report-retry"
        @click="emit('retry')"
        >重新获取</el-button
      >
    </div>

    <div v-else class="report-body">
      <div class="score-row">
        <div class="score">
          <div class="score-num" data-testid="report-score">{{ report.overallScore }}</div>
          <div class="score-label">综合总分</div>
        </div>
        <div ref="chartEl" class="radar" data-testid="report-radar" />
      </div>

      <section v-if="report.scoreBreakdown?.items?.length" class="score-audit">
        <div class="audit-head">
          <h4>评分依据</h4>
          <el-tag size="small" type="success" effect="plain">逐题可复算</el-tag>
        </div>
        <div class="audit-formula">{{ report.scoreBreakdown.formula }}</div>
        <p class="audit-note">
          基于 {{ report.scoreBreakdown.questionCount }} 道有效题的逐题评分计算；追问只计该题最后一次作答。
          编码题权重 {{ report.scoreBreakdown.weights.coding }}，其他题权重
          {{ report.scoreBreakdown.weights.other }}。
        </p>
        <div class="audit-flags">
          <span>评分规则 {{ report.scoreBreakdown.quality.rubricVersions?.join(', ') || '历史版本' }}</span>
          <span v-if="report.scoreBreakdown.quality.modelNames?.length">
            模型 {{ report.scoreBreakdown.quality.modelNames.join(', ') }}
          </span>
          <span v-if="report.scoreBreakdown.quality.nonAnswerQuestions">
            未作答 {{ report.scoreBreakdown.quality.nonAnswerQuestions }} 题
          </span>
          <span v-if="report.scoreBreakdown.quality.degradedQuestions">
            降级评分 {{ report.scoreBreakdown.quality.degradedQuestions }} 题
          </span>
          <span v-if="report.scoreBreakdown.quality.skippedQuestions">
            跳过 {{ report.scoreBreakdown.quality.skippedQuestions }} 题
          </span>
        </div>
        <el-table :data="report.scoreBreakdown.items" size="small" class="audit-table">
          <el-table-column prop="title" label="评分单元" min-width="170" show-overflow-tooltip />
          <el-table-column label="题分" width="72" align="center">
            <template #default="{ row }">{{ row.score }} / 10</template>
          </el-table-column>
          <el-table-column label="维度" min-width="180">
            <template #default="{ row }">{{ dimensionSummary(row.dimensions) }}</template>
          </el-table-column>
          <el-table-column label="权重" width="64" align="center">
            <template #default="{ row }">×{{ row.weight }}</template>
          </el-table-column>
          <el-table-column label="贡献" width="76" align="center">
            <template #default="{ row }">{{ row.contributionPct }}%</template>
          </el-table-column>
        </el-table>
      </section>

      <h4>总评</h4>
      <p class="summary">{{ report.summary }}</p>

      <el-row :gutter="16">
        <el-col :span="12">
          <h4 class="good">✦ 亮点</h4>
          <ul class="list">
            <li v-for="(s, i) in report.strengths" :key="i">{{ s }}</li>
          </ul>
        </el-col>
        <el-col :span="12">
          <h4 class="bad">✧ 薄弱点</h4>
          <ul class="list weak">
            <li v-for="(w, i) in report.weaknesses" :key="i">
              <b>{{ w.kp }}</b>：{{ w.desc }}
            </li>
          </ul>
        </el-col>
      </el-row>

      <h4>改进建议</h4>
      <ul class="list">
        <li v-for="(s, i) in report.suggestions" :key="i">{{ s }}</li>
      </ul>

      <template v-if="report.questionReviews?.length">
        <h4>逐题复盘</h4>
        <el-table :data="report.questionReviews" size="small">
          <el-table-column prop="title" label="题目" min-width="200" show-overflow-tooltip />
          <el-table-column prop="score" label="得分" width="70" align="center">
            <template #default="{ row }">
              <span class="q-score">{{ row.score }} / 10</span>
            </template>
          </el-table-column>
          <el-table-column prop="oneLineComment" label="一句话点评" min-width="260" show-overflow-tooltip />
        </el-table>
      </template>
    </div>
  </el-dialog>
</template>

<style scoped>
.generating,
.failed {
  padding: 24px;
  text-align: center;
  color: var(--ci-text-3);
}
.retry-hint {
  margin: 12px 0 0;
  font-size: 13px;
  color: var(--ci-text-3);
}
.retry-btn {
  margin-top: 14px;
}
.score-row {
  display: flex;
  gap: 24px;
  align-items: center;
  background: var(--ci-bg-soft);
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  padding: 16px 20px;
}
.score {
  text-align: center;
  flex: 0 0 130px;
}
.score-num {
  font-size: 48px;
  font-weight: 800;
  line-height: 1.1;
  background: var(--ci-gradient);
  -webkit-background-clip: text;
  background-clip: text;
  -webkit-text-fill-color: transparent;
}
.score-label {
  color: var(--ci-text-3);
  font-size: 13px;
  margin-top: 2px;
}
.radar {
  flex: 1;
  height: 260px;
}
.score-audit {
  margin-top: 14px;
  padding: 14px 16px;
  border: 1px solid var(--ci-border);
  border-radius: var(--ci-radius-sm);
  background: var(--ci-surface-2);
}
.audit-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.audit-head h4 {
  margin: 0;
}
.audit-formula {
  margin-top: 8px;
  font-family: 'JetBrains Mono', 'Cascadia Code', Consolas, monospace;
  font-size: 12.5px;
  color: var(--ci-primary-strong);
  word-break: break-all;
}
.audit-note {
  margin: 7px 0 9px;
  font-size: 12.5px;
  line-height: 1.7;
  color: var(--ci-text-3);
}
.audit-flags {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--ci-text-3);
}
.audit-table {
  margin-top: 4px;
}
h4 {
  margin: 16px 0 8px;
  color: var(--ci-text);
  font-size: 14.5px;
}
h4.good {
  color: var(--ci-success);
}
h4.bad {
  color: var(--ci-danger);
}
.summary {
  margin: 0;
  color: var(--ci-text-2);
  line-height: 1.75;
  white-space: pre-wrap;
}
.list {
  margin: 0;
  padding-left: 18px;
  color: var(--ci-text-2);
  line-height: 1.9;
  font-size: 13.5px;
}
.list.weak li {
  color: #c04045;
}
.q-score {
  font-weight: 700;
  color: var(--ci-primary-strong);
}
</style>
