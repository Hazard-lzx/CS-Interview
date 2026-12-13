import { computed, ref, type Ref } from 'vue'
import { clearCodeDrafts, loadCodeDrafts, persistCodeDrafts } from '@/utils/codeDraft'

interface UseCodeDraftOptions {
  language: Ref<string>
  code: Ref<string>
  scope: () => string | null
  starterFor: (language: string) => string
  enabled?: () => boolean
}

/**
 * 多语言代码草稿状态。
 *
 * 只管理草稿数据与“是否有未保存修改”，不直接依赖 Monaco；
 * 页面负责把返回的目标代码写入编辑器。
 */
export function useCodeDraft(options: UseCodeDraftOptions) {
  const drafts = ref<Record<string, string>>({})
  const savedDrafts = ref<Record<string, string>>({})
  const submittedDrafts = ref<Record<string, string>>({})

  function resetState(): void {
    drafts.value = {}
    savedDrafts.value = {}
    submittedDrafts.value = {}
  }

  function restore(): Record<string, string> {
    const draftScope = options.scope()
    const saved = draftScope ? loadCodeDrafts(draftScope) : {}
    drafts.value = { ...saved }
    savedDrafts.value = { ...saved }
    submittedDrafts.value = {}
    return saved
  }

  function switchLanguage(next: string, currentCode = options.code.value) {
    const previous = options.language.value
    if (next === previous) {
      return { changed: false as const, previous, next, code: currentCode }
    }
    drafts.value[previous] = currentCode
    const nextCode = drafts.value[next] ?? options.starterFor(next)
    drafts.value[next] = nextCode
    options.language.value = next
    options.code.value = nextCode
    return { changed: true as const, previous, next, code: nextCode }
  }

  function save(currentCode = options.code.value): boolean {
    const draftScope = options.scope()
    if (!draftScope) return false
    drafts.value[options.language.value] = currentCode
    persistCodeDrafts(draftScope, drafts.value)
    savedDrafts.value = { ...drafts.value }
    return true
  }

  function markReset(currentCode = options.code.value): void {
    drafts.value[options.language.value] = currentCode
    save(currentCode)
  }

  function markSubmitted(language: string, currentCode: string): void {
    drafts.value[language] = currentCode
    submittedDrafts.value[language] = currentCode
  }

  function clearStored(): void {
    const draftScope = options.scope()
    if (draftScope) clearCodeDrafts(draftScope)
  }

  const hasDirtyCode = computed(() => {
    if (options.enabled && !options.enabled()) return false
    const value = options.code.value
    const language = options.language.value
    return (
      value.trim() !== '' &&
      value !== options.starterFor(language) &&
      value !== savedDrafts.value[language] &&
      value !== submittedDrafts.value[language]
    )
  })

  return {
    drafts,
    savedDrafts,
    submittedDrafts,
    hasDirtyCode,
    resetState,
    restore,
    switchLanguage,
    save,
    markReset,
    markSubmitted,
    clearStored,
  }
}
