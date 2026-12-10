/** 代码草稿本地存储：按练习题目 / 面试场次与题目隔离，按语言保存 */
const PREFIX = 'cs_code_draft:'

export function loadCodeDrafts(scope: string): Record<string, string> {
  try {
    const raw = localStorage.getItem(PREFIX + scope)
    if (!raw) return {}
    const parsed: unknown = JSON.parse(raw)
    if (!parsed || typeof parsed !== 'object') return {}
    const out: Record<string, string> = {}
    for (const [lang, code] of Object.entries(parsed as Record<string, unknown>)) {
      if (typeof code === 'string') out[lang] = code
    }
    return out
  } catch {
    return {}
  }
}

export function persistCodeDrafts(scope: string, drafts: Record<string, string>): void {
  try {
    localStorage.setItem(PREFIX + scope, JSON.stringify(drafts))
  } catch {
    /* 存储不可用时忽略，不影响作答 */
  }
}

export function clearCodeDrafts(scope: string): void {
  try {
    localStorage.removeItem(PREFIX + scope)
  } catch {
    /* ignore */
  }
}
