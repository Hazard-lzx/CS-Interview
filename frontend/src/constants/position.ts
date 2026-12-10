/** 岗位方向枚举（与后端 InterviewCreateDTO @Pattern 保持一致） */
export interface PositionOption {
  label: string
  value: string
}

/** 可用于选择的岗位方向 */
export const POSITION_OPTIONS: PositionOption[] = [
  { label: '后端开发', value: 'backend' },
  { label: '前端开发', value: 'frontend' },
  { label: '算法', value: 'algorithm' },
  { label: '测试开发', value: 'test_ops' },
  { label: '通用', value: 'common' },
]

/** 展示用岗位名称映射 */
export const POSITION_LABEL: Record<string, string> = {
  backend: '后端',
  frontend: '前端',
  algorithm: '算法',
  test_ops: '测试',
  common: '通用',
}
