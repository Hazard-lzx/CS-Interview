import axios from 'axios'
import type { R } from '@/types'
import { ElMessage } from 'element-plus'

// 统一 HTTP 客户端：注入 JWT、解包 R{code,message,data}、401 自动刷新 Token 重试
export const http = axios.create({ baseURL: '' })

const TOKEN_KEY = 'cs_token'
const REFRESH_KEY = 'cs_refresh_token'

export function getToken(): string {
  return localStorage.getItem(TOKEN_KEY) || ''
}

/** 强制登出：清存储并跳登录页 */
function forceLogout() {
  localStorage.removeItem(TOKEN_KEY)
  localStorage.removeItem(REFRESH_KEY)
  if (!location.pathname.startsWith('/login')) {
    location.href = '/login'
  }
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

http.interceptors.response.use(
  (resp) => {
    const body = resp.data as R<unknown>
    if (body && typeof body.code === 'number' && body.code !== 0) {
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message))
    }
    return resp
  },
  async (err) => {
    const original = err.config || {}
    if (err.response?.status === 401 && !original._retried && !String(original.url).includes('/auth/')) {
      original._retried = true
      refreshing = refreshing || refreshToken()
      const newToken = await refreshing.finally(() => (refreshing = null))
      if (newToken) {
        original.headers = { ...original.headers, Authorization: `Bearer ${newToken}` }
        return http.request(original)
      }
      forceLogout()
    } else if (err.response?.status === 401) {
      forceLogout()
    } else {
      ElMessage.error(err.response?.data?.message || '网络异常，请稍后重试')
    }
    return Promise.reject(err)
  },
)

/** GET，返回解包后的 data */
export async function get<T>(url: string, params?: object): Promise<T> {
  const resp = await http.get<R<T>>(url, { params })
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
