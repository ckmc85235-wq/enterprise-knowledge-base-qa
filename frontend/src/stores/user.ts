import { defineStore } from 'pinia'
import { ref, computed } from 'vue'
import { authApi } from '@/api'
import router from '@/router'

export interface LoginUser {
  id: number
  username: string
  role: string
  realName?: string
}

export const useUserStore = defineStore('user', () => {
  const token = ref<string>(localStorage.getItem('token') || '')
  const userInfo = ref<LoginUser | null>(null)

  const isLoggedIn = computed(() => !!token.value)

  function setToken(t: string) {
    token.value = t
    localStorage.setItem('token', t)
  }

  async function login(username: string, password: string) {
    const res = await authApi.login({ username, password })
    const data = res.data as any
    setToken(data.token)
    if (data.refreshToken) localStorage.setItem('refreshToken', data.refreshToken)
    userInfo.value = {
      id: data.userId,
      username: data.username,
      role: data.role,
      realName: data.realName,
    }
    return data
  }

  async function register(username: string, password: string, realName?: string) {
    const res = await authApi.register({ username, password, realName })
    const data = res.data as any
    if (data?.token) {
      setToken(data.token)
      if (data.refreshToken) localStorage.setItem('refreshToken', data.refreshToken)
      userInfo.value = {
        id: data.userId,
        username: data.username,
        role: data.role,
        realName: data.realName,
      }
    }
    return data
  }

  async function fetchMe() {
    try {
      const res = await authApi.me()
      userInfo.value = res.data as any
      return userInfo.value
    } catch (e) {
      return null
    }
  }

  function logout() {
    token.value = ''
    userInfo.value = null
    localStorage.removeItem('token')
    localStorage.removeItem('refreshToken')
    router.push('/login')
  }

  function hasRole(role: string) {
    return userInfo.value?.role === role
  }

  return {
    token,
    userInfo,
    isLoggedIn,
    setToken,
    login,
    register,
    fetchMe,
    logout,
    hasRole,
  }
})
