/**
 * 引用卡显隐判定（前端版，与后端 AnswerGuard 对齐）：
 * 无答案回答 = 同时满足「长度 ≤ maxLength + 命中拒答词 + 不含引用角标」。
 * 含引用角标的回答视为有实质内容（引用卡照常显示）——修复对带引用长回答的误伤。
 * 词表与阈值启动时从后端拉取（GET /api/meta/refusal-marks），失败降级本地兜底。
 */
const FALLBACK_MARKS = [
  '没有足够信息',
  '没有相关信息',
  '未检索到相关',
  '知识库中没有',
  '无法回答',
  '未找到相关',
  '没有相关内容',
  '未涵盖',
]
const FALLBACK_MAX_LENGTH = 30

let marks: string[] = FALLBACK_MARKS
let maxLength = FALLBACK_MAX_LENGTH

export async function initRefusalConfig(): Promise<void> {
  try {
    const token = localStorage.getItem('token')
    const resp = await fetch('/api/meta/refusal-marks', {
      headers: { Authorization: token ? `Bearer ${token}` : '' },
    })
    if (resp.ok) {
      const body = await resp.json()
      if (body?.data?.marks?.length) {
        marks = body.data.marks
        maxLength = body.data.maxLength ?? FALLBACK_MAX_LENGTH
      }
    }
  } catch {
    // 未登录/后端旧版本：降级本地兜底词表
  }
}

export function isNoAnswerContent(text?: string): boolean {
  if (!text) return false
  const t = text.trim()
  if (t.length > maxLength) return false
  if (!marks.some((m) => t.includes(m))) return false
  if (/\[\d{1,3}]/.test(t)) return false
  return true
}
