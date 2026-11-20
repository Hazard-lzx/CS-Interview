/**
 * fetch 版 SSE 客户端（M7 上下文包 §3.6）：
 * EventSource 无法带 Authorization 头，故用 fetch + ReadableStream 手动解析
 * `event:` / `data:` 帧并分发回调。
 */
export interface SseHandlers {
  [event: string]: (data: any) => void
}

export interface SseConnection {
  abort: () => void
  /** 流结束（服务端 complete 或网络断开）时 resolve */
  done: Promise<void>
}

export function connectSse(url: string, handlers: SseHandlers): SseConnection {
  const controller = new AbortController()
  let resolveDone: () => void = () => {}
  const done = new Promise<void>((r) => (resolveDone = r))

  ;(async () => {
    try {
      const token = localStorage.getItem('cs_token')
      const resp = await fetch(url, {
        headers: token ? { Authorization: `Bearer ${token}` } : {},
        signal: controller.signal,
      })
      if (!resp.ok || !resp.body) {
        handlers['error']?.({ code: resp.status, message: `SSE 连接失败 HTTP ${resp.status}` })
        return
      }
      const reader = resp.body.getReader()
      const decoder = new TextDecoder('utf-8')
      let buffer = ''

      for (;;) {
        const { value, done: finished } = await reader.read()
        if (finished) break
        buffer += decoder.decode(value, { stream: true })

        // SSE 帧以空行分隔；data 可多行拼接
        let sep: number
        while ((sep = buffer.indexOf('\n\n')) >= 0) {
          const frame = buffer.slice(0, sep)
          buffer = buffer.slice(sep + 2)
          let event = 'message'
          const dataLines: string[] = []
          for (const line of frame.split('\n')) {
            if (line.startsWith('event:')) event = line.slice(6).trim()
            else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
          }
          const dataRaw = dataLines.join('\n')
          let data: any = dataRaw
          if (dataRaw) {
            try {
              data = JSON.parse(dataRaw)
            } catch {
              /* ping 等空数据保持字符串 */
            }
          }
          handlers[event]?.(data)
        }
      }
    } catch (e: unknown) {
      if ((e as Error)?.name !== 'AbortError') {
        handlers['error']?.({ code: 0, message: 'SSE 连接中断' })
      }
    } finally {
      resolveDone()
    }
  })()

  return { abort: () => controller.abort(), done }
}
