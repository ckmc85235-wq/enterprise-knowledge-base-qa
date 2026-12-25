/**
 * 推荐问题共享请求：Layout 预热与 ChatView 加载共用同一 inflight promise，
 * 避免同 kbId 双请求；结果落 sessionStorage 供会话内复用。
 */
const inflight = new Map<number, Promise<string[] | null>>()

export function fetchSuggestionsShared(kbId: number): Promise<string[] | null> {
  const cached = sessionStorage.getItem('suggest:' + kbId)
  if (cached) {
    try {
      const data = JSON.parse(cached)
      if (Array.isArray(data) && data.length) return Promise.resolve(data)
    } catch {
      sessionStorage.removeItem('suggest:' + kbId)
    }
  }
  const existing = inflight.get(kbId)
  if (existing) return existing
  const token = localStorage.getItem('token')
  const p = fetch(`/api/chat/suggestions?kbId=${kbId}`, {
    headers: token ? ({ Authorization: `Bearer ${token}` } as Record<string, string>) : {},
  })
    .then(r => (r.ok ? r.json() : null))
    .then(j => {
      const d = j?.data
      if (Array.isArray(d) && d.length) {
        sessionStorage.setItem('suggest:' + kbId, JSON.stringify(d))
        return d as string[]
      }
      return null
    })
    .catch(() => null)
    .finally(() => inflight.delete(kbId))
  inflight.set(kbId, p)
  return p
}
