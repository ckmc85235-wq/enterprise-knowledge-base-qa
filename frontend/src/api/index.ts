import axios, { type AxiosInstance, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import router from '@/router'
import { useUserStore } from '@/stores/user'

export interface ApiResult<T = any> {
  code: number
  message: string
  traceId?: string
  data: T
}

const http: AxiosInstance = axios.create({
  timeout: 60000,
})

let isOfflineAlerting = false
export function notifyOffline() {
  if (isOfflineAlerting) return
  isOfflineAlerting = true
  ElMessage.error('网络连接已断开，请检查网络后重试')
  setTimeout(() => {
    isOfflineAlerting = false
  }, 3000)
}

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  if (!navigator.onLine) {
    notifyOffline()
    return Promise.reject(new axios.Cancel('offline'))
  }
  const token = localStorage.getItem('token')
  if (token && config.headers) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

let isRedirectingToLogin = false
let lastRateLimitAt = 0
let lastNetworkErrorAt = 0

/** 网络层失败（无响应）统一中文提示，2 秒内只弹一次 */
function notifyNetworkError() {
  const now = Date.now()
  if (now - lastNetworkErrorAt < 2000) return
  lastNetworkErrorAt = now
  ElMessage.error('网络异常或文件过大，请检查网络后重试')
}

function notifyRateLimit(message?: string) {
  const now = Date.now()
  if (now - lastRateLimitAt < 800) return
  lastRateLimitAt = now
  ElMessage.warning(message || '操作过于频繁，请稍后再试')
}

function handleUnauthorized(message?: string) {
  if (isRedirectingToLogin) return
  isRedirectingToLogin = true
  const store = useUserStore()
  store.token = ''
  store.userInfo = null
  localStorage.removeItem('token')
  localStorage.removeItem('refreshToken')
  ElMessage.warning(message || '登录已过期，请重新登录')
  setTimeout(() => {
    router.push('/login')
    isRedirectingToLogin = false
  }, 800)
}

/**
 * 访问令牌 2 小时、刷新令牌 7 天（后端轮换 + 重放检测）。
 * 刷新必须单飞：并发刷新会触发后端的 reuse 检测，直接吊销该用户全部令牌。
 */
let refreshing: Promise<string | null> | null = null

function refreshAccessToken(): Promise<string | null> {
  if (refreshing) return refreshing
  const refreshToken = localStorage.getItem('refreshToken')
  if (!refreshToken) return Promise.resolve(null)
  refreshing = axios
    .post('/auth/refresh', { refreshToken })
    .then((r) => {
      const data = (r.data as any)?.data
      if (!data?.token) return null
      localStorage.setItem('token', data.token)
      if (data.refreshToken) localStorage.setItem('refreshToken', data.refreshToken)
      return data.token as string
    })
    .catch(() => null)
    .finally(() => {
      refreshing = null
    })
  return refreshing
}

/** 登录/注册/刷新走的是"凭证判定"，401 表示输错了账号密码，不是会话过期 */
const AUTH_ENTRY = ['/auth/login', '/auth/register', '/auth/refresh']
function isAuthEntry(url?: string) {
  return !!url && AUTH_ENTRY.some((path) => url.includes(path))
}

http.interceptors.response.use(
  (response) => {
    const res = response.data as ApiResult
    if (typeof res === 'object' && res !== null && 'code' in res) {
      if (res.code !== 0) {
        if (res.code === 401) {
          if (isAuthEntry(response.config?.url)) {
            ElMessage.error(res.message || '用户名或密码错误')
          } else {
            handleUnauthorized(res.message)
          }
        } else if (res.code === 4290) {
          notifyRateLimit(res.message)
        } else {
          ElMessage.error(res.message || '请求失败')
        }
        const failure: any = new Error(res.message || '请求失败')
        failure.notified = true
        return Promise.reject(failure)
      }
    }
    return res as unknown as AxiosResponse
  },
  async (error) => {
    if (axios.isCancel(error)) {
      return Promise.reject(error)
    }
    const status = error.response?.status
    const silent = (error.config as any)?.silentError === true
    if (status === 401) {
      const cfg: any = error.config
      const msg: string = error.response?.data?.message || ''
      if (msg.includes('认证服务暂时不可用')) {
        error.message = '认证服务暂时不可用（依赖服务异常），请稍后再试'
        ElMessage.error(error.message)
      } else if (isAuthEntry(cfg?.url)) {
        error.message = msg || '用户名或密码错误'
        ElMessage.error(error.message)
      } else if (cfg && !cfg.__retried) {
        // 访问令牌过期：先静默刷新再重放一次，刷新失败才判定为会话结束
        const fresh = await refreshAccessToken()
        if (fresh) {
          cfg.__retried = true
          cfg.headers = { ...(cfg.headers || {}), Authorization: `Bearer ${fresh}` }
          return http.request(cfg)
        }
        handleUnauthorized('登录已过期，请重新登录')
      } else {
        handleUnauthorized('登录已过期，请重新登录')
      }
      error.notified = true
    } else if (status === 429) {
      notifyRateLimit(error.response?.data?.message)
      error.notified = true
    } else if (!error.response) {
      notifyNetworkError()
      error.message = '网络异常或文件过大，请检查网络后重试'
      error.notified = true
    } else {
      const msg = error.response?.data?.message || error.message || '请求失败'
      error.message = msg
      if (!silent) {
        ElMessage.error(msg)
      }
      error.notified = !silent
    }
    return Promise.reject(error)
  },
)

export default http

// ============ Auth ============
export const authApi = {
  login: (data: { username: string; password: string }) =>
    http.post<any, ApiResult<any>>('/auth/login', data),
  register: (data: { username: string; password: string; realName?: string }) =>
    http.post<any, ApiResult<any>>('/auth/register', data),
  me: () => http.get<any, ApiResult<any>>('/auth/me'),
  logout: () => http.post<any, ApiResult<any>>('/auth/logout'),
}

// ============ User ============
export const userApi = {
  page: (params?: any) => http.get<any, ApiResult<any>>('/api/user/page', { params }),
  create: (data: any) => http.post<any, ApiResult<any>>('/api/user', data),
  update: (id: number, data: any) => http.put<any, ApiResult<any>>(`/api/user/${id}`, data),
  resetPassword: (id: number, password: string) =>
    http.put<any, ApiResult<any>>(`/api/user/${id}/password`, { password }),
  remove: (id: number) => http.delete<any, ApiResult<any>>(`/api/user/${id}`),
}

// ============ Knowledge Base ============
export const kbApi = {
  list: (params?: any) => http.get<any, ApiResult<any>>('/api/kb', { params }),
  detail: (id: number) => http.get<any, ApiResult<any>>(`/api/kb/${id}`),
  create: (data: any) => http.post<any, ApiResult<any>>('/api/kb', data),
  update: (id: number, data: any) => http.put<any, ApiResult<any>>(`/api/kb/${id}`, data),
  delete: (id: number) => http.delete<any, ApiResult<any>>(`/api/kb/${id}`),
  getById: (id: number) => http.get<any, ApiResult<any>>(`/api/kb/${id}`),
  members: (id: number) => http.get<any, ApiResult<any>>(`/api/kb/${id}/members`),
  addMember: (id: number, data: any) => http.post<any, ApiResult<any>>(`/api/kb/${id}/members`, data),
  removeMember: (id: number, userId: number) =>
    http.delete<any, ApiResult<any>>(`/api/kb/${id}/members/${userId}`),
  joinKb: (id: number, reason?: string) =>
    http.post<any, ApiResult<any>>(`/api/kb/${id}/join`, { reason: reason || '' }),
  myJoinRequests: () => http.get<any, ApiResult<any[]>>('/api/kb/join/mine'),
  joinRequests: (id: number) => http.get<any, ApiResult<any[]>>(`/api/kb/${id}/join-requests`),
  activities: (id: number, limit = 20) =>
    http.get<any, ApiResult<any[]>>(`/api/kb/${id}/activities`, { params: { limit } }),
  reviewJoin: (requestId: number, approve: boolean) =>
    http.post<any, ApiResult<any>>(`/api/kb/join/${requestId}/review`, { approve }),
  pendingJoinRequests: () => http.get<any, ApiResult<any[]>>('/api/kb/join-requests/pending'),
}

export const documentApi = {
  list: (kbId: number, params?: any) =>
    http.get<any, ApiResult<any>>(`/api/kb/${kbId}/documents`, { params }),
  upload: (kbId: number, file: File) => {
    const formData = new FormData()
    formData.append('file', file)
    return http.post<any, ApiResult<any>>(`/api/kb/${kbId}/documents`, formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 300000,
    })
  },
  ocrUpload: (kbId: number, file: File) => {
    const formData = new FormData()
    formData.append('file', file)
    return http.post<any, ApiResult<any>>(`/api/kb/${kbId}/documents/ocr`, formData, {
      headers: { 'Content-Type': 'multipart/form-data' },
      timeout: 300000,
      silentError: true,
    } as any)
  },
  delete: (kbId: number, id: number) =>
    http.delete<any, ApiResult<any>>(`/api/kb/${kbId}/documents/${id}`),
  reparse: (kbId: number, id: number) =>
    http.post<any, ApiResult<any>>(`/api/kb/${kbId}/documents/${id}/reparse`),
  chunks: (kbId: number, id: number, limit = 2000) =>
    http.get<any, ApiResult<any>>(`/api/kb/${kbId}/documents/${id}/chunks`, { params: { limit } }),
  parseLogs: (kbId: number, id: number) =>
    http.get<any, ApiResult<any>>(`/api/kb/${kbId}/documents/${id}/parse-logs`),
}

export const chatApi = {
  sessions: (kbId?: number, days?: number) =>
    http.get<any, ApiResult<any>>('/api/chat/sessions', { params: { kbId } }),
  createSession: (kbId: number) => http.post<any, ApiResult<any>>('/api/chat/sessions', { kbId }),
  deleteSession: (id: number) => http.delete<any, ApiResult<any>>(`/api/chat/sessions/${id}`),
  history: (sessionId: number) =>
    http.get<any, ApiResult<any>>(`/api/chat/sessions/${sessionId}/messages`),
  suggestions: (kbId: number) =>
    http.get<any, ApiResult<string[]>>('/api/chat/suggestions', { params: { kbId } }),
  feedback: (messageId: number, feedback: 'LIKE' | 'DISLIKE', reason?: string, note?: string) =>
    http.post<any, ApiResult<any>>(`/api/chat/messages/${messageId}/feedback`, { feedback, reason, note }),
  retrieve: (kbId: number, query: string) =>
    http.post<any, ApiResult<any>>(`/api/kb/${kbId}/retrieve`, { query }),
}

export const dashboardApi = {
  summary: () => http.get<any, ApiResult<any>>('/api/dashboard/summary'),
}

export const adminApi = {
  stats: () => http.get<any, ApiResult<any>>('/api/admin/stats'),
  health: () => http.get<any, ApiResult<any>>('/api/admin/health'),
  qualityTrend: (days: number) =>
    http.get<any, ApiResult<any>>('/api/admin/quality-trend', { params: { days } }),
  citationStats: () => http.get<any, ApiResult<any>>('/api/admin/citation-stats'),
  logs: (params?: any) => http.get<any, ApiResult<any>>('/api/admin/logs', { params }),
  config: () => http.get<any, ApiResult<any>>('/api/admin/model-config'),
  updateConfig: (data: any) => http.put<any, ApiResult<any>>('/api/admin/model-config', data),
  reindex: () => http.post<any, ApiResult<any>>('/api/admin/reindex'),
    feedback: (feedback?: string, reason?: string) =>
    http.get<any, ApiResult<any>>('/api/admin/feedback', { params: { feedback, reason } }),
  feedbackBatchToKb: (messageIds: number[], kbId: number) =>
    http.post<any, ApiResult<any>>('/api/admin/feedback/batch-to-kb', { messageIds, kbId }),
  feedbackReasons: () =>
    http.get<any, ApiResult<any>>('/api/admin/feedback/reasons'),
  experiment: (kbId: number) =>
    http.post<any, ApiResult<any>>('/api/admin/experiments', null, { params: { kbId } }),
  experimentHistory: () => http.get<any, ApiResult<any>>('/api/admin/experiment/history'),
  experimentDelete: (name: string) => http.delete<any, ApiResult<any>>(`/api/admin/experiment?name=${encodeURIComponent(name)}`),
  experimentContent: (name: string) =>
    http.get<any, ApiResult<string>>(`/api/admin/experiment/content?name=${encodeURIComponent(name)}`),
  experimentDownload: async (name: string) => {
    const res: any = await http.get(`/api/admin/experiment/download?name=${encodeURIComponent(name)}`, { responseType: 'blob' })
    return res instanceof Blob ? res : (res?.data instanceof Blob ? res.data : new Blob([JSON.stringify(res ?? '')]))
  },
  feedbackToKb: (messageId: number, kbId: number) =>
    http.post<any, ApiResult<any>>(`/api/admin/feedback/${messageId}/to-kb`, { kbId }),
}
