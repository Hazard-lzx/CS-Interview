/**
 * ECharts 运行时模块：只被 chartLoader 动态 import。
 * 这里使用具名静态导入，保证 Rollup 能 tree-shake 未用到的图表类型。
 */
import * as echarts from 'echarts/core'
import { LineChart, RadarChart } from 'echarts/charts'
import { GridComponent, LegendComponent, RadarComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([
  LineChart,
  RadarChart,
  GridComponent,
  LegendComponent,
  RadarComponent,
  TooltipComponent,
  CanvasRenderer,
])

export default echarts
