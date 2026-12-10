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

const chartEl = ref<HTMLDivElement>()
let chart: ReturnType<typeof echarts.init> | null = null

function renderRadar(report: InterviewReportVO) {
  if (!chartEl.value) return
  chart = chart || echarts.init(chartEl.value)
  const dims = report.dimensionScores || {}
  chart.setOption({
    radar: {
      indicator: Object.keys(DIM_NAMES).map((k) => ({ name: DIM_NAMES[k], max: 100 })),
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
            value: Object.keys(DIM_NAMES).map((k) => dims[k] ?? 0),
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
              <span class="q-score">{{ row.score }}</span>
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
