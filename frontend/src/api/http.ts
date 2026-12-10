import axios from 'axios'
import type { AxiosRequestConfig } from 'axios'
import type { R } from '@/types'
import { ElMessage } from 'element-plus'
import router from '@/router'

/** 全局默认超时：避免请求无限挂起（上传大文件等个别请求可单独放宽） */
const DEFAULT_TIMEOUT = 60_000

/** 业务请求配置：silent 用于轮询类请求，失败时不弹全局提示，由页面自行展示错误态 */
export interface CiRequestConfig extends AxiosRequestConfig {
  silent?: boolean
}

// 统一 HTTP 客户端：注入 JWT、解包 R{code,message,data}、401 自动刷新 Token 重试
export const http = axios.create({ baseURL: '', timeout: DEFAULT_TIMEOUT })

const TOKEN_KEY = 'cs_token'
const REFRESH_KEY = 'cs_refresh_token'

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) || ''
}

/** 登录失效跳转中：并发 401 只跳一次，同时让页面离开守卫直接放行 */
let authRedirecting = false

export function isAuthRedirecting(): boolean {
  return authRedirecting
}

/** 强制登出：清存储并在 SPA 内跳登录页，带上原地址供登录后返回 */
export function forceLogout() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(REFRESH_KEY)
  // 已在跳转中（并发 401）不重复导航
  if (authRedirecting) return
  const current = router.currentRoute.value
  // 落地页 / 登录 / 注册属于公开页，不跳转，避免重定向循环
  if (current.meta.blank === true) return
  authRedirecting = true
  router
    .replace({ path: '/login', query: { redirect: current.fullPath } })
    .catch(() => {
      /* 导航被取消时忽略，登录态已清除 */
    })
    .finally(() => {
      authRedirecting = false
    })
}

http.interceptors.request.use((config) => {
  const token = getToken()
  if (token) config.headers.Authorization = `Bearer ${token}`
  return config
})

/** 单飞刷新：并发 401 只发一次 refresh 请求 */
let refreshing: Promise<string | null> | null = null

async function refreshToken(): Promise<string | null> {
  const rt = localStorage.getItem(REFRESH_KEY)
  if (!rt) return null
  try {
    const resp = await axios.post<R<{ accessToken: string; refreshToken: string }>>(
      '/api/auth/refresh',
      { refreshToken: rt },
      { timeout: 15_000 },
    )
    const data = resp.data?.data
    if (resp.data?.code === 0 && data?.accessToken) {
      localStorage.setItem(TOKEN_KEY, data.accessToken)
      if (data.refreshToken) localStorage.setItem(REFRESH_KEY, data.refreshToken)
      return data.accessToken
    }
  } catch {
    /* refresh 失败走登出 */
  }
  return null
}

/** 单飞刷新：并发 401（含 SSE）只发一次 refresh 请求 */
export function refreshAccessToken(): Promise<string | null> {
  if (!refreshing) {
    refreshing = refreshToken().finally(() => {
      refreshing = null
    })
  }
  return refreshing
}

http.interceptors.response.use(
  (resp) => {
    const body = resp.data as R<unknown>
    if (body && typeof body.code === 'number' && body.code !== 0) {
      if (!(resp.config as CiRequestConfig).silent) {
        ElMessage.error(body.message || '请求失败')
      }
      return Promise.reject(new Error(body.message))
    }
    return resp
  },
  async (err) => {
    const original = (err.config || {}) as CiRequestConfig & { _retried?: boolean }
    if (err.response?.status === 401 && !original._retried && !String(original.url).includes('/auth/')) {
      original._retried = true
      const newToken = await refreshAccessToken()
      if (newToken) {
        original.headers = { ...original.headers, Authorization: `Bearer ${newToken}` }
        return http.request(original)
      }
      forceLogout()
    } else if (err.response?.status === 401) {
      forceLogout()
    } else if (!original.silent) {
      const isTimeout = err.code === 'ECONNABORTED' || /timeout/i.test(String(err.message))
      ElMessage.error(
        isTimeout ? '请求超时，请稍后重试' : err.response?.data?.message || '网络异常，请稍后重试',
      )
    }
    return Promise.reject(err)
  },
)

/** GET，返回解包后的 data（config 可指定超时 / silent） */
export async function get<T>(url: string, params?: object, config?: CiRequestConfig): Promise<T> {
  const resp = await http.get<R<T>>(url, { params, ...config })
  return resp.data.data
}

/** POST，返回解包后的 data */
export async function post<T>(url: string, body?: object): Promise<T> {
  const resp = await http.post<R<T>>(url, body)
  return resp.data.data
}

/** PUT，返回解包后的 data */
export async function put<T>(url: string, body?: object): Promise<T> {
  const resp = await http.put<R<T>>(url, body)
  return resp.data.data
}

/** DELETE，返回解包后的 data */
export async function del<T>(url: string): Promise<T> {
  const resp = await http.delete<R<T>>(url)
  return resp.data.data
}

/** 文件上传（multipart/form-data），返回解包后的 data */
export async function upload<T>(url: string, file: File): Promise<T> {
  const form = new FormData()
  form.append('file', file)
  const resp = await http.post<R<T>>(url, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
  return resp.data.data
}
