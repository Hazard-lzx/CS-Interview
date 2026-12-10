import { ElMessageBox } from 'element-plus'
import { keyApi } from '@/api'

async function hasUsableKey(): Promise<boolean> {
  const keys = await keyApi.list()
  return keys.some((k) => k.isDefault && k.status === 1)
}

/** 只检查是否存在默认可用的 Key，不弹窗、不跳转（用于提前提示） */
export async function checkAiReady(): Promise<boolean> {
  try {
    return await hasUsableKey()
  } catch {
    return false
  }
}

/**
 * AI 功能前置检查：必须存在「默认且状态可用」的 Key。
 * 无可用 Key 时只提示，不主动跳转，调用方可以保留表单/作答现场。
 */
export async function ensureAiReady(action = '使用 AI 功能'): Promise<boolean> {
  let ready: boolean
  try {
    ready = await hasUsableKey()
  } catch {
    /* 拦截器已提示 */
    return false
  }
  if (ready) return true
  try {
    await ElMessageBox.alert(
      `当前没有默认可用的 AI Key，无法${action}。请先在「模型配置」添加 Key 并设为默认后再试。`,
      '需要配置 AI Key',
      { confirmButtonText: '知道了', type: 'warning' },
    )
  } catch {
    /* 用户关闭弹窗 */
  }
  return false
}
