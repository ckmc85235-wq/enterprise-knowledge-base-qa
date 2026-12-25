<template>
  <div class="answer">
    <div v-html="stableHtml"></div>
    <div v-html="tailHtml"></div>
  </div>
</template>

<script setup lang="ts">
import { computed } from 'vue'
import MarkdownIt from 'markdown-it'
import hljs from 'highlight.js'
import 'highlight.js/styles/github.css'

const props = defineProps<{ content: string }>()

const md = new MarkdownIt({
  html: false,
  linkify: true,
  highlight(code, lang) {
    if (lang && hljs.getLanguage(lang)) {
      return hljs.highlight(code, { language: lang }).value
    }
    return hljs.highlightAuto(code).value
  },
})

let cachedPrefix = ''
let cachedHtml = ''

/* 模型常把列表写成"条件： - 项1 - 项2"挤在一行，先补换行，否则 markdown 不认 */
function normalizeMarkdown(src: string): string {
  const s = src.replace(/([：:；;。])\s*[-*]\s+/g, '$1\n- ')
  if (!/\n[-*]\s/.test(s)) return s
  return s.replace(/([\u4e00-\u9fa5A-Za-z）)])\s+[-*]\s+(?=[\u4e00-\u9fa5A-Za-z（(])/g, '$1\n- ')
}

function splitPoint(src: string): number {
  if (src.length < 400) return 0
  const cut = src.lastIndexOf('\n\n')
  if (cut <= 0) return 0
  const prefix = src.slice(0, cut)
  if ((prefix.match(/```/g) || []).length % 2 !== 0) return 0
  return cut
}

const stableHtml = computed(() => {
  const src = normalizeMarkdown(props.content || '')
  const cut = splitPoint(src)
  if (cut === 0) {
    return ''
  }
  const prefix = src.slice(0, cut)
  if (prefix !== cachedPrefix) {
    cachedPrefix = prefix
    cachedHtml = md.render(prefix)
  }
  return cachedHtml
})

const tailHtml = computed(() => {
  const src = normalizeMarkdown(props.content || '')
  const cut = splitPoint(src)
  return md.render(cut === 0 ? src : src.slice(cut))
})
</script>

<style scoped>
.answer {
  line-height: 1.7;
  color: var(--kb-ink, #0f172a);
  word-break: break-word;
}
.answer :deep(p) {
  margin: 0 0 10px;
}
html.dark .answer {
  line-height: 1.9;
  letter-spacing: 0.012em;
}
html.dark .answer :deep(p) {
  margin: 0 0 14px;
}
html.dark .answer :deep(li) {
  margin: 4px 0;
}
.answer :deep(p:last-child) {
  margin-bottom: 0;
}
.answer :deep(pre) {
  background: var(--kb-hover, #f8fafc);
  padding: 12px;
  border-radius: 8px;
  overflow: auto;
}
.answer :deep(code) {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
</style>
