import type * as Monaco from 'monaco-editor'

let monacoPromise: Promise<typeof Monaco> | null = null

/** 按需加载 Monaco：仅算法题/面试手撕时调用，选择题页面不下载编辑器资源 */
export function loadMonaco(): Promise<typeof Monaco> {
  if (!monacoPromise) {
    monacoPromise = import('@/monaco').then((m) => m.default)
  }
  return monacoPromise
}
