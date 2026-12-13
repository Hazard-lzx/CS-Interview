import type { QuestionDetailVO } from '@/types'

export const CODE_LANGUAGES = [
  { value: 'java', label: 'Java' },
  { value: 'python3', label: 'Python 3' },
  { value: 'javascript', label: 'JavaScript' },
] as const

const MONACO_LANGUAGE: Record<string, string> = {
  java: 'java',
  python3: 'python',
  javascript: 'javascript',
}

export function toMonacoLanguage(language: string): string {
  return MONACO_LANGUAGE[language] || 'java'
}

export function codeLanguageLabel(language: string): string {
  return CODE_LANGUAGES.find((item) => item.value === language)?.label || language
}

export function starterCodeFor(
  codeMetas: QuestionDetailVO['codeMetas'] | undefined,
  language: string,
): string {
  return codeMetas?.[language]?.starterCode || ''
}
