import { ref } from 'vue'
import { judgeApi } from '@/api'
import type { JudgeResultVO } from '@/types'

interface PollJudgeOptions {
  intervalMs?: number
  maxRounds?: number
}

interface PollRunOptions {
  isCurrent?: () => boolean
  onFinished?: (result: JudgeResultVO) => void
  onTimeout?: () => void
  onError?: () => void
}

/**
 * 判题结果轮询。
 *
 * start() 会停止上一轮并自动处理超时、异常和过期响应；
 * isCurrent 由调用方提供，用于页面切题或流程结束时丢弃旧结果。
 */
export function useJudgePolling(options: PollJudgeOptions = {}) {
  const intervalMs = options.intervalMs ?? 2000
  const maxRounds = options.maxRounds ?? 60
  const result = ref<JudgeResultVO | null>(null)
  const polling = ref(false)
  let timer: ReturnType<typeof setTimeout> | null = null
  let generation = 0

  function stop(): void {
    generation += 1
    if (timer) clearTimeout(timer)
    timer = null
    polling.value = false
  }

  function start(submissionNo: string, runOptions: PollRunOptions = {}): void {
    stop()
    const currentGeneration = generation
    polling.value = true
    result.value = null

    const stillCurrent = () => currentGeneration === generation && (runOptions.isCurrent?.() ?? true)

    const poll = (round: number) => {
      if (!stillCurrent()) return
      if (round > maxRounds) {
        polling.value = false
        runOptions.onTimeout?.()
        return
      }
      timer = setTimeout(async () => {
        if (!stillCurrent()) return
        try {
          const value = await judgeApi.get(submissionNo)
          if (!stillCurrent()) return
          if (value.status === 'FINISHED' || value.status === 'FAILED') {
            result.value = value
            polling.value = false
            runOptions.onFinished?.(value)
            return
          }
          poll(round + 1)
        } catch {
          if (!stillCurrent()) return
          polling.value = false
          runOptions.onError?.()
        }
      }, intervalMs)
    }

    poll(0)
  }

  return { result, polling, start, stop }
}
