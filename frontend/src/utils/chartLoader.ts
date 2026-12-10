/** ECharts 按需加载入口：本文件不静态引入 echarts，避免路由 chunk 提前拉取图表资源 */

export type EChartsModule = typeof import('echarts/core')
export type EChartsInstance = ReturnType<EChartsModule['init']>

let chartsPromise: Promise<EChartsModule> | null = null

export function loadCharts(): Promise<EChartsModule> {
  if (!chartsPromise) {
    chartsPromise = import('./chartRuntime')
      .then((m) => m.default)
      .catch((e) => {
        // 加载失败不缓存失败 Promise，下次渲染时允许重试
        chartsPromise = null
        throw e
      })
  }
  return chartsPromise
}
