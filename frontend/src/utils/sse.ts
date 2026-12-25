import { ElMessage } from 'element-plus'

export interface SseHandlers {
  onEvent: (event: string, data: any) => void
}

export async function streamChat(
  payload: { sessionId?: number | null; kbId: number; question: string; directDocAsk?: boolean },
  handlers: SseHandlers,
  signal?: AbortSignal,
) {
  const token = localStorage.getItem('token')
  const response = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Authorization: token ? `Bearer ${token}` : '',
    },
    body: JSON.stringify(payload),
    signal,
  })
  if (response.status === 401) {
    const message = await response.text()
    const infraDown = message.includes('认证服务暂时不可用')
    if (!infraDown) {
      localStorage.removeItem('token')
    }
    ElMessage.warning(infraDown
      ? '认证服务暂时不可用，请稍后再试'
      : '登录已过期，请重新登录')
    if (!infraDown) {
      setTimeout(() => {
        window.location.href = '/login'
      }, 800)
    }
    const err = new Error(infraDown ? '认证服务暂时不可用' : 'unauthorized')
    err.name = 'AuthExpired'
    throw err
  }
  if (!response.ok || !response.body) {
    if (response.status === 503) {
      throw new Error('系统繁忙，请稍后重试')
    }
    let message = `请求失败 (${response.status})`
    try {
      const body = await response.json()
      message = body.message || message
    } catch {
      // ignore
    }
    throw new Error(message)
  }
  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  // abort 时主动 cancel reader：只 abort signal 时，挂起中的 read() 不一定被拒绝，循环就卡死在这里
  if (signal) {
    signal.addEventListener('abort', () => { reader.cancel().catch(() => {}) }, { once: true })
  }
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      const frames = buffer.split('\n\n')
      buffer = frames.pop() || ''
      for (const frame of frames) {
        parseFrame(frame, handlers)
      }
    }
    if (buffer.trim()) {
      parseFrame(buffer, handlers)
    }
  } catch (e: any) {
    if (e?.name === 'AbortError' || signal?.aborted) {
      return
    }
    throw e
  } finally {
    reader.cancel().catch(() => {})
  }
}

function parseFrame(frame: string, handlers: SseHandlers) {
  let event = 'message'
  const dataLines: string[] = []
  for (const raw of frame.split('\n')) {
    const line = raw.trim()
    if (!line) continue
    if (line.startsWith('event:')) event = line.slice(6).trim()
    else if (line.startsWith('data:')) dataLines.push(line.slice(5).trim())
  }
  if (!dataLines.length) return
  const text = dataLines.join('\n')
  try {
    handlers.onEvent(event, JSON.parse(text))
  } catch {
    handlers.onEvent(event, text)
  }
}
