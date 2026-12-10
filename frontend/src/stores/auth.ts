import { defineStore } from 'pinia'
import { authApi } from '@/api'

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('cs_token') || '',
    username: localStorage.getItem('cs_username') || '',
  }),
  actions: {
    async login(username: string, password: string) {
      const vo = await authApi.login(username, password)
      this.token = vo.accessToken
      this.username = username
      localStorage.setItem('cs_token', vo.accessToken)
      localStorage.setItem('cs_refresh_token', vo.refreshToken)
      localStorage.setItem('cs_username', username)
    },
    async logout() {
      const refreshToken = localStorage.getItem('cs_refresh_token') || undefined
      try {
        // 通知后端将 access/refresh Token 拉黑（失败不阻塞本地登出）
        await authApi.logout(refreshToken)
      } catch {
        /* 网络或服务异常时仍清除本地登录态 */
      } finally {
        this.token = ''
        localStorage.removeItem('cs_token')
        localStorage.removeItem('cs_refresh_token')
        localStorage.removeItem('cs_username')
      }
    },
  },
})
