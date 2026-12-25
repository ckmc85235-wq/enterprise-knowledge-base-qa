<template>
  <details class="quote">
    <summary class="head">
      <span class="idx">[{{ item.index }}]</span>
      <span class="title" :title="item.documentTitle || '未命名文档'">{{ item.documentTitle || '未命名文档' }}</span>
      <span class="badge">引用依据</span>
      <span v-if="path" class="path" :title="path">{{ path }}</span>
      <span v-if="hasScore" class="score">相关度 {{ item.score!.toFixed(3) }}</span>
    </summary>
    <div class="detail" @click.stop>
        <div v-if="snippetHtml" class="snippet" v-html="snippetHtml"></div>
        <div class="ops">
          <button
            v-if="kbId && item.documentId"
            class="op"
            :disabled="chunkPanelLoading && chunkPanel.documentId === item.documentId"
            @click="toggleChunks"
          >
            查看所在文档上下文（原文）
          </button>
          <button v-if="kbId && item.documentId" class="op" @click="gotoDocument">定位到原文</button>
          <button class="op" @click="copyContent">复制片段</button>
        </div>
    </div>
</details>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { chunkPanel, chunkPanelLoading, openChunkPanel } from '@/stores/chunkPanel'

const props = defineProps<{
  item: {
    index?: number
    documentId?: number
    chunkId?: number
    documentTitle?: string
    pageNo?: number
    heading?: string
    score?: number
    content?: string
    quote?: string
    articleRanges?: { no?: string; start?: number; end?: number; primary?: boolean }[]
  }
  kbId?: number
}>()

const router = useRouter()

const hasScore = computed(() => typeof props.item.score === 'number' && props.item.score >= 0.1)

const articles = computed(() => {
  const matches = (props.item.content || '').match(/第[一二三四五六七八九十百千零\d]+条/g) || []
  const uniq = [...new Set(matches)]
  if (!uniq.length) return ''
  return uniq.slice(0, 3).join(' · ') + (uniq.length > 3 ? ' 等' : '')
})

const META_MARK = /【|验证状态|审核|入库日期|用户点赞/

const path = computed(() => {
  const parts: string[] = []
  if (props.item.pageNo) parts.push(`第 ${props.item.pageNo} 页`)
  const heading = (props.item.heading || '').replace(/\s+/g, ' ').trim()
  if (heading && !META_MARK.test(heading)) parts.push(heading)
  if (articles.value) parts.push(`涉及条文 ${articles.value}`)
  return parts.join(' · ')
})

const STATUS_PREFIX = /^(?:(?:用户点赞|用户点踩|AI\s*审核通过|AI\s*审核不通过|待审核|已归档)[\s·，,]*|\d{4}[-/]\d{1,2}[-/]\d{1,2}[\s·，,]*)+/

const snippetText = computed(() => {
  const raw = (props.item.content || '')
    .replace(/【[^】]{0,40}】/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .replace(STATUS_PREFIX, '')
    .replace(/^[\s·，,]+/, '')
    .trim()
  return raw.length > 200 ? raw.slice(0, 200) + '…' : raw
})

function escapeHtml(text: string) {
  return text.replace(/[&<>"']/g, (ch) => {
    if (ch === '&') return '&amp;'
    if (ch === '<') return '&lt;'
    if (ch === '>') return '&gt;'
    if (ch === '"') return '&quot;'
    return '&#39;'
  })
}

const snippetHtml = computed(() => {
  const raw = props.item.content || ''
  // 优先按答案实际引用的那句定位：非条款文档没有 articleRanges，只按块开头显示会让人以为引用错了
  const q = (props.item.quote || '').replace(/\s+/g, ' ').trim()
  if (q.length >= 8) {
    const exact = raw.replace(/\s+/g, ' ')
    let at = exact.indexOf(q.slice(0, Math.min(30, q.length)))
    if (at < 0) {
      // 引用句与原文常只差标点（"SP指向" vs "SP：指向"），标点归一后再定位
      const norm = (str: string) => {
        let out = ''
        const map: number[] = []
        for (let i = 0; i < str.length; i++) {
          const ch = str[i]
          if (/[\s：:，,。；;、·\-—()（）"“”'']/.test(ch)) continue
          out += ch
          map.push(i)
        }
        return { out, map }
      }
      const c = norm(exact)
      const qn = norm(q).out
      const hit = qn ? c.out.indexOf(qn.slice(0, Math.min(30, qn.length))) : -1
      if (hit >= 0) {
        at = c.map[hit]
      }
    }
    if (at >= 0) {
      const flat = raw.replace(/\s+/g, ' ')
      // 窗口收到句边界：往前到上一句的句号之后，往后到本句结束，避免把邻句的寄存器清单一起贴出来
      const back = flat.slice(Math.max(0, at - 60), at)
      const cut = Math.max(back.lastIndexOf('。'), back.lastIndexOf('；'), back.lastIndexOf('？'), back.lastIndexOf('！'))
      const start = cut >= 0 ? Math.max(0, at - 60) + cut + 1 : Math.max(0, at - 24)
      const after = flat.slice(at + q.length, at + q.length + 140)
      const stop = after.search(/[。；？！]/)
      const end = stop >= 0 ? at + q.length + stop + 1 : Math.min(flat.length, at + q.length + 70)
      const from = at - start
      const to = Math.min(end - start, from + q.length)
      const slice = flat.slice(start, end)
      return (start > 0 ? '…' : '') + escapeHtml(slice.slice(0, from))
        + '<mark>' + escapeHtml(slice.slice(from, to)) + '</mark>'
        + escapeHtml(slice.slice(to)) + (end < flat.length ? '…' : '')
    }
  }
  const ranges = (props.item.articleRanges || []).filter(
    (r) => typeof r.start === 'number' && typeof r.end === 'number' && r.start >= 0 && r.end > r.start,
  )
  // 一条一块后，块内唯一的「第X条」往往覆盖整段：整块涂黄等于没高亮，还不如出纯文本
  const covered = ranges.reduce((sum, r) => sum + ((r.end as number) - (r.start as number)), 0)
  if (covered >= raw.length * 0.7) return escapeHtml(snippetText.value)
  // 高亮窗口锚定“主条款”（后端按答案内容标定）；无标记时回退到块内第一条
  const first = ranges.find((r) => r.primary) || ranges.find((r) => (r.start as number) < raw.length)
  if (!first) return escapeHtml(snippetText.value)
  const start = Math.max(0, (first.start as number) - 12)
  const end = Math.min(raw.length, start + 240)
  const slice = raw.slice(start, end).replace(/[\r\n\t]/g, ' ')
  let html = start > 0 ? '…' : ''
  let cursor = 0
  for (const range of ranges) {
    const from = Math.max(0, (range.start as number) - start)
    const to = Math.min(slice.length, (range.end as number) - start)
    if (to <= cursor || from >= slice.length) continue
    if (from > cursor) html += escapeHtml(slice.slice(cursor, from))
    html += '<mark>' + escapeHtml(slice.slice(from, to)) + '</mark>'
    cursor = to
  }
  html += escapeHtml(slice.slice(cursor))
  return html + (end < raw.length ? '…' : '')
})

async function toggleChunks() {
  await openChunkPanel({
    title: props.item.documentTitle || '文档',
    kbId: props.kbId,
    documentId: props.item.documentId,
    chunkId: props.item.chunkId,
  })
}

function gotoDocument() {
  if (!props.kbId || !props.item.documentId) return
  router.push({
    path: `/kb/${props.kbId}/documents`,
    query: {
      docId: String(props.item.documentId),
      chunkId: String(props.item.chunkId || ''),
    },
  })
}

async function copyContent() {
  const text = props.item.content || ''
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success('片段已复制')
  } catch {
    ElMessage.error('复制失败，请手动选择文本')
  }
}
</script>

<style scoped>
.quote {
  background: var(--kb-panel, #fff);
  border-radius: 12px;
  padding: 12px 14px;
  margin-bottom: 10px;
  box-shadow: var(--kb-shadow, 0 1px 2px rgba(15, 23, 42, 0.04));
  cursor: pointer;
  transition: box-shadow 0.2s ease;
}
.quote:hover {
  box-shadow: var(--kb-shadow-2, 0 2px 10px rgba(15, 23, 42, 0.07));
}
.head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  list-style: none;
  cursor: pointer;
}
.head::-webkit-details-marker {
  display: none;
}
.idx {
  flex: 0 0 auto;
  font-size: 11.5px;
  line-height: 18px;
  padding: 0 6px;
  border-radius: 5px;
  background: var(--kb-accent-soft, #eef2ff);
  color: var(--kb-accent-ink, #4d6bfe);
}
.title {
  flex: 0 1 auto;
  min-width: 0;
  max-width: 46%;
  font-size: 13.5px;
  font-weight: 600;
  color: var(--kb-ink, #1e293b);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.badge {
  flex: 0 0 auto;
  font-size: 11px;
  line-height: 18px;
  padding: 0 8px;
  border-radius: 6px;
  background: var(--kb-accent-soft, #f0f4ff);
  color: var(--kb-accent-ink, #4d6bfe);
}
.path {
  flex: 1 1 auto;
  min-width: 0;
  font-size: 12px;
  color: var(--kb-faint, #94a3b8);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.score {
  flex: 0 0 auto;
  font-size: 12px;
  color: var(--kb-faint, #94a3b8);
}
.detail {
  display: flex;
  flex-direction: column;
  margin-top: 10px;
}
.snippet {
  background: var(--kb-hover, #f8fafc);
  border-radius: 8px;
  padding: 10px 12px;
  font-size: 12.5px;
  line-height: 1.75;
  color: var(--kb-ink-2, #475569);
  display: -webkit-box;
  -webkit-line-clamp: 4;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}
html.dark .snippet {
  background: var(--kb-card, #2c3137);
  font-size: 13px;
  line-height: 1.85;
  -webkit-line-clamp: 5;
}
html.dark .quote {
  background: var(--kb-panel-2);
}
.ops {
  display: flex;
  gap: 20px;
  margin-top: 10px;
  padding-left: 2px;
  flex: 0 0 auto;
}
.op {
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 12.5px;
  font-family: inherit;
  color: var(--kb-accent-ink, #4d6bfe);
  cursor: pointer;
}
.op:hover {
  text-decoration: underline;
}
.op:disabled {
  color: var(--kb-faint, #a5b4fc);
  cursor: default;
}
.snippet :deep(mark) {
  background: var(--kb-warn-soft, #fef3c7);
  color: inherit;
  border-radius: 3px;
  padding: 0 2px;
}
.snippet :deep(.hl-law) {
  color: var(--kb-link, #1d4ed8);
  font-weight: 600;
}
.snippet :deep(.hl-term) {
  color: var(--kb-warn, #b45309);
  background: var(--kb-warn-soft, #fef3c7);
  border-radius: 3px;
  padding: 0 2px;
}
</style>
