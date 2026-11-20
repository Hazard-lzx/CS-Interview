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
    logout() {
      this.token = ''
      localStorage.removeItem('cs_token')
      localStorage.removeItem('cs_refresh_token')
      localStorage.removeItem('cs_username')
    },
  },
})
