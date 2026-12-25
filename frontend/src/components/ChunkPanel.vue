<template>
  <teleport to="body">
    <transition name="panel-slide">
      <div v-if="chunkPanel.visible" class="chunk-panel" @click.stop>
        <div class="panel-head">
          <span class="panel-title">{{ (chunkPanel.title || '文档') }} · 分块原文</span>
          <button class="panel-close" @click="closeChunkPanel">✕</button>
        </div>
        <div class="chunks-tip">所在文档的分块上下文（当前分块已高亮）：</div>
        <el-empty v-if="!chunkPanelChunks.length && !chunkPanelLoading" description="没有分块" :image-size="48" />
      <div v-loading="chunkPanelLoading" class="chunks-list">
        <div
          v-for="chunk in visibleChunks"
          :key="chunk.id"
          class="chunk-item"
          :class="{ current: chunk.id === chunkPanel.chunkId }"
        >
            <div class="chunk-meta">
              #{{ chunk.chunkIndex }}
              <span v-if="chunk.pageNo"> · 第 {{ chunk.pageNo }} 页</span>
              <span v-if="chunk.heading"> · {{ chunk.heading }}</span>
              <span> · {{ chunk.charCount }} 字</span>
            </div>
            <div class="chunk-content" v-html="renderedChunks[chunk.id]"></div>
          </div>
          <div class="locate-bar">
            <el-button size="small" type="primary" plain round @click="locateCurrentChunk">
              ⌖ 定位到当前分块
            </el-button>
          </div>
        </div>
      </div>
    </transition>
  </teleport>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, watch } from 'vue'
import {
  chunkPanel,
  chunkPanelChunks,
  chunkPanelLoading,
  closeChunkPanel,
  locateCurrentChunk,
} from '@/stores/chunkPanel'

// 法条关键信息高亮（渲染结果按 chunkId 缓存，防 v-html 重复重设闪烁）
const renderedChunks = computed(() => {
  const map: Record<number, string> = {}
  for (const c of chunkPanelChunks.value) {
    const raw = c.content || ''
    const esc = raw
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;')
    map[c.id] = esc
      .replace(/(第[一二三四五六七八九十百千零\d]+[条款项章])/g, '<span class="hl-law">$1</span>')
      .replace(/(【[^】]{1,24}】)/g, '<span class="hl-term">$1</span>')
  }
  return map
})

// 确定性滚动：直接查 .current 元素并手动设置列表 scrollTop（不依赖 ref 回调时机，不波及其他滚动容器）
function scrollToCurrent() {
  const el = document.querySelector('.chunk-panel .chunk-item.current') as HTMLElement | null
  const list = document.querySelector('.chunk-panel .chunks-list') as HTMLElement | null
  if (!el || !list) return
  const top = el.offsetTop - list.offsetTop - list.clientHeight / 2 + el.clientHeight / 2
  list.scrollTo({ top: Math.max(0, top), behavior: 'smooth' })
}

// 标题碎片过滤：非当前分块且字数 ≤ 24（目录/标题被切的碎片）不显示，避免列表被重复标题刷屏
const visibleChunks = computed(() =>
  chunkPanelChunks.value.filter(
    (c) => c.id === chunkPanel.chunkId || (c.charCount || (c.content || '').length) > 24
  )
)

function locateCurrent() {
  scrollToCurrent()
}

// 点击面板与引用卡以外区域自动关闭（延后挂载避开打开那次点击的冒泡）
function onGlobalClick(e: MouseEvent) {
  const t = e.target as HTMLElement
  if (t.closest('.chunk-panel')) return
  if (t.closest('.quote')) return
  closeChunkPanel()
}

watch(
  () => chunkPanel.visible,
  (v) => {
    if (v) {
      document.addEventListener('click', onGlobalClick)
      // 打开即定位：分块已缓存时立即滚；滑入 transition（0.35s）结束后再补偿一次
      nextTick(() => scrollToCurrent())
      setTimeout(scrollToCurrent, 400)
    } else {
      document.removeEventListener('click', onGlobalClick)
    }
  }
)

onBeforeUnmount(() => {
  document.removeEventListener('click', onGlobalClick)
})
</script>

<style scoped>
/* ═══ 分块原文面板：右侧固定浮层（teleport 到 body） ═══ */
.chunk-panel {
  position: fixed;
  top: 0;
  right: 0;
  height: 100vh;
  width: 45%;
  min-width: 420px;
  background: var(--kb-panel, #fff);
  border-left: 1px solid var(--kb-line, #e2e8f0);
  box-shadow: -12px 0 40px rgba(0, 0, 0, 0.28);
  padding: 18px 20px;
  overflow: auto;
  z-index: 2000;
}
.panel-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}
.panel-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--kb-ink, #1e293b);
}
.panel-close {
  width: 28px;
  height: 28px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--kb-muted, #64748b);
  cursor: pointer;
  font-size: 14px;
  transition: background 0.2s ease;
}
.panel-close:hover {
  background: var(--kb-hover, #f1f5f9);
  color: var(--kb-ink, #1e293b);
}
.panel-slide-enter-active,
.panel-slide-leave-active {
  transition: transform 0.35s cubic-bezier(0.22, 1, 0.36, 1), opacity 0.3s ease;
}
.panel-slide-enter-from,
.panel-slide-leave-to {
  transform: translateX(100%);
  opacity: 0;
}
.chunks-tip {
  color: var(--kb-muted, #64748b);
  font-size: 12px;
  margin-bottom: 4px;
}
.chunks-list {
  max-height: calc(100vh - 140px);
  overflow: auto;
  border: 1px solid var(--kb-line, #e2e8f0);
  border-radius: 6px;
  background: var(--kb-panel, #fff);
  padding: 6px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.chunk-item {
  padding: 6px 8px;
  border-radius: 4px;
  border: 1px solid transparent;
}
.chunk-item.current {
  background: var(--kb-accent-soft, #eff6ff);
  border-color: var(--kb-accent, #3b82f6);
}
.chunk-meta {
  color: var(--kb-faint, #94a3b8);
  font-size: 12px;
  margin-bottom: 4px;
}
.chunk-content {
  color: var(--kb-ink, #1e293b);
  font-size: 14px;
  line-height: 1.8;
  white-space: pre-wrap;
  word-break: break-word;
}
.chunk-content :deep(.hl-law) {
  color: var(--kb-link, #1d4ed8);
  font-weight: 600;
}
.chunk-content :deep(.hl-term) {
  color: var(--kb-warn, #b45309);
  font-weight: 600;
  background: var(--kb-warn-soft, #fef3c7);
  border-radius: 3px;
  padding: 0 2px;
}
.locate-bar {
  position: sticky;
  bottom: 0;
  display: flex;
  justify-content: flex-end;
  padding: 8px 4px 4px;
  background: linear-gradient(to top, var(--kb-panel, #fff) 60%, transparent);
}
</style>
