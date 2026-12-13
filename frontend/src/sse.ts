/**
 * fetch 版 SSE 客户端：
 * EventSource 无法带 Authorization 头，故用 fetch + ReadableStream 手动解析
 * `event:` / `data:` 帧并分发回调。
 */
import { forceLogout, refreshAccessToken } from '@/api/http'

export type SseHandlers<Events extends object> = Partial<{
  [K in keyof Events]: (data: Events[K]) => void
}>

export interface SseConnection {
  abort: () => void
  /** 流结束（服务端 complete 或网络断开）时 resolve */
  done: Promise<void>
}

/** 首字节超时：服务端 15s 心跳，超过 20s 仍未收到响应头则主动断开并重连 */
const CONNECT_TIMEOUT_MS = 20_000

export function connectSse<Events extends object>(
  url: string,
  handlers: SseHandlers<Events>,
): SseConnection {
  const controller = new AbortController()
  const emit = (event: string, payload: unknown) => {
    const handler = (
      handlers as Record<string, ((data: unknown) => void) | undefined>
    )[event]
    handler?.(payload)
  }
  let resolveDone: () => void = () => {}
  const done = new Promise<void>((r) => (resolveDone = r))
  let connectTimer: ReturnType<typeof setTimeout> | null = null
  const clearConnectTimer = () => {
    if (connectTimer) clearTimeout(connectTimer)
    connectTimer = null
  }

  const request = (token: string | null) =>
    fetch(url, {
      headers: token ? { Authorization: `Bearer ${token}` } : {},
      signal: controller.signal,
    })

  ;(async () => {
    try {
      connectTimer = setTimeout(() => controller.abort(), CONNECT_TIMEOUT_MS)
      let resp = await request(localStorage.getItem('cs_token'))
      // access token 过期：刷新后重试一次（与 axios 拦截器行为一致）
      if (resp.status === 401) {
        const newToken = await refreshAccessToken()
        if (!newToken) {
          emit('error', { code: 401, message: '登录已过期，请重新登录' })
          forceLogout()
          return
        }
        resp = await request(newToken)
        if (resp.status === 401) {
          emit('error', { code: 401, message: '登录已过期，请重新登录' })
          forceLogout()
          return
        }
      }
      if (!resp.ok || !resp.body) {
        emit('error', { code: resp.status, message: `SSE 连接失败 HTTP ${resp.status}` })
        return
      }
      emit('open', {})
      // 已建立连接，取消首字节看门狗
      clearConnectTimer()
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
          let data: unknown = dataRaw
          if (dataRaw) {
            try {
              data = JSON.parse(dataRaw)
            } catch {
              /* ping 等空数据保持字符串 */
            }
          }
          emit(event, data)
        }
      }
    } catch (e: unknown) {
      if ((e as Error)?.name !== 'AbortError') {
        emit('error', { code: 0, message: 'SSE 连接中断' })
      }
    } finally {
      clearConnectTimer()
      resolveDone()
    }
  })()

  return { abort: () => controller.abort(), done }
}
