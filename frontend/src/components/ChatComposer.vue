<template>
  <div class="composer-box">
    <el-input
      :model-value="modelValue"
      type="textarea"
      :autosize="{ minRows: 1, maxRows: 6 }"
      placeholder="输入问题…"
      @update:model-value="(v: string) => emit('update:modelValue', v)"
      @keydown.enter.exact.prevent="emit('send')"
    />
    <div class="ctx">
      <div class="chips">
        <span v-if="docState === 'loading'" class="doc-chip">正在读取文档…</span>
        <span v-else-if="docState === 'empty'" class="doc-chip">当前知识库暂无文档</span>
        <button v-else-if="docState === 'error'" type="button" class="doc-chip doc-chip-error" @click="emit('retryDocs')">文档加载失败，点击重试</button>
        <template v-else>
          <button
            v-for="d in shownDocs"
            :key="d.id"
            class="doc-chip"
            :title="d.title || d.fileName"
            :aria-label="`按文档提问：${d.title || d.fileName}`"
            @click="emit('fillDoc', d)"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <path d="M14 3.5H7.5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h9a2 2 0 0 0 2-2V8z" />
              <path d="M13.5 3.5V8H19" />
            </svg>
            <span>{{ d.title || d.fileName }}</span>
          </button>
          <span v-if="hiddenCount" class="doc-chip more" :title="moreTitle" :aria-label="moreTitle">+{{ hiddenCount }}</span>
          <span class="sr-only">{{ docsA11yText }}</span>
        </template>
      </div>
      <button
        class="ctx-more"
        :title="viewDocsTitle"
        :aria-label="viewDocsTitle"
        @click="emit('viewDocs')"
      >查看全部 →</button>
    </div>
    <div class="composer-foot">
      <span class="pill-wrap" :class="{ locked: kbLocked }">
        <span class="pill">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 3.5 4 8l8 4.5L20 8z" />
            <path d="m4 12 8 4.5L20 12M4 16l8 4.5L20 16" />
          </svg>
          <span>{{ kbName }}</span>
          <svg class="chev" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="m7 10 5 5 5-5" />
          </svg>
        </span>
        <select v-model="kbProxy" :disabled="kbLocked" aria-label="选择知识库" title="切换知识库会开始新对话">
          <option v-for="kb in kbs" :key="kb.id" :value="kb.id">{{ kb.name }}</option>
        </select>
      </span>
      <button
        v-if="sending"
        class="send-btn stop"
        aria-label="停止生成"
        @click="emit('stop')"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <rect x="7" y="7" width="10" height="10" rx="2" />
        </svg>
      </button>
      <button
        v-else
        class="send-btn"
        :class="{ on: !isDisabled && (modelValue || '').trim() }"
        :disabled="isDisabled"
        :title="buttonTitle"
        :aria-label="buttonTitle"
        @click="emit('send')"
      >
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M5 12h14M13 6l6 6-6 6" />
        </svg>
      </button>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'

const props = defineProps<{
  modelValue?: string
  sending?: boolean
  kbId?: number
  sendDisabled?: boolean
  disabledReason?: string
  kbs?: any[]
  docs?: any[]
  docState?: string
  /** 数据库中该知识库的真实文档总数；docs 只是首页若干条，不能用它的长度计数 */
  docTotal?: number | null
  kbLocked?: boolean
}>()
const emit = defineEmits<{
  (e: 'update:modelValue', v: string): void
  (e: 'send'): void
  (e: 'stop'): void
  (e: 'changeKb', id: number): void
  (e: 'fillDoc', doc: any): void
  (e: 'viewDocs'): void
  (e: 'retryDocs'): void
}>()

const isDisabled = computed(() => !!props.sending || !props.kbId || !!props.sendDisabled)
const buttonTitle = computed(() => {
  if (props.disabledReason) return props.disabledReason
  if (!(props.modelValue || '').trim()) return '请输入问题后发送'
  return '发送消息'
})

const kbName = computed(() =>
  (props.kbs || []).find((k: any) => Number(k.id) === Number(props.kbId))?.name || '选择知识库')
const kbProxy = computed({
  get: () => props.kbId ?? '',
  set: (v: string) => emit('changeKb', Number(v)),
})

const limit = ref(3)
function syncLimit() {
  limit.value = window.innerWidth < 640 ? 1 : window.innerWidth < 1024 ? 2 : 3
}
onMounted(() => {
  syncLimit()
  window.addEventListener('resize', syncLimit)
})
onBeforeUnmount(() => window.removeEventListener('resize', syncLimit))

const docs = computed(() => props.docs || [])
/** 只认后端分页接口的 total；docs 只是首页若干条，不能用它的长度当作库内总数 */
const totalDocs = computed(() => {
  if (props.docTotal == null) return docs.value.length
  const t = Number(props.docTotal)
  return Number.isFinite(t) && t >= 0 ? t : docs.value.length
})
const shownDocs = computed(() => docs.value.slice(0, limit.value))
const loadedHiddenDocs = computed(() => docs.value.slice(limit.value))
const hiddenCount = computed(() => Math.max(0, totalDocs.value - shownDocs.value.length))
const nameOf = (d: any) => d.title || d.fileName || '未命名文档'
const loadedHiddenNames = computed(() => loadedHiddenDocs.value.map(nameOf).join('、'))
const moreTitle = computed(() => {
  if (!hiddenCount.value) return ''
  if (loadedHiddenDocs.value.length >= hiddenCount.value && loadedHiddenNames.value) {
    return `另有 ${hiddenCount.value} 篇文档：${loadedHiddenNames.value}`
  }
  return `另有 ${hiddenCount.value} 篇文档，点击「查看全部」查看完整列表`
})
const docsA11yText = computed(() => {
  if (props.docTotal == null) return '正在读取当前知识库的文档数量'
  return `当前知识库共 ${totalDocs.value} 篇文档，此处显示前 ${shownDocs.value.length} 篇：${shownDocs.value.map(nameOf).join('、')}`
})
const viewDocsTitle = computed(() =>
  props.docTotal == null ? '查看当前知识库全部文档' : `查看当前知识库全部 ${totalDocs.value} 篇文档`)
</script>

<style scoped>
.composer-box {
  width: 100%;
  background: var(--kb-panel, #fff);
  border: 1px solid var(--kb-line-strong, rgba(16, 18, 20, 0.13));
  border-radius: 20px;
  padding: 12px 12px 9px;
  box-shadow: var(--kb-shadow, 0 1px 2px rgba(16, 18, 20, 0.04));
  transition: border-color 0.18s ease, box-shadow 0.18s ease;
}
.composer-box:focus-within {
  border-color: var(--kb-accent, #4d6bfe);
  box-shadow: 0 0 0 3px var(--kb-accent-soft, rgba(77, 107, 254, 0.16));
}
.composer-box :deep(.el-textarea__inner) {
  border: none !important;
  box-shadow: none !important;
  padding: 0 !important;
  font-size: 15px !important;
  line-height: 1.7 !important;
  background: transparent !important;
  resize: none !important;
  color: var(--kb-ink, #101214) !important;
}
.composer-box :deep(.el-textarea__inner::placeholder) {
  color: var(--kb-faint, #64748b);
}
.ctx {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-top: 9px;
  min-width: 0;
}
.chips {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  min-width: 0;
}
.doc-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 26px;
  padding: 0 9px;
  border-radius: 6px;
  background: var(--kb-hover, #f7f7f8);
  border: 1px solid var(--kb-line, rgba(16, 18, 20, 0.075));
  font-size: 12px;
  color: var(--kb-ink-2, #475569);
  max-width: 210px;
  font-family: inherit;
  transition: border-color 0.15s ease, background 0.15s ease, color 0.15s ease;
}
button.doc-chip {
  cursor: pointer;
}
button.doc-chip:hover {
  border-color: var(--kb-accent, #4d6bfe);
  background: var(--kb-accent-soft, #eef2ff);
  color: var(--kb-accent-ink, #3f5ce6);
}
button.doc-chip.doc-chip-error {
  cursor: pointer;
  color: var(--kb-danger, #a02424);
  background: var(--kb-danger-soft, #fdf2f2);
  border-color: var(--kb-danger, #a02424);
}
button.doc-chip.doc-chip-error:hover {
  border-color: var(--kb-danger, #a02424);
  background: var(--kb-danger-soft, #fbe9e9);
  color: var(--kb-danger, #a02424);
}
.doc-chip span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.doc-chip svg {
  width: 13px;
  height: 13px;
  flex: none;
  color: var(--kb-muted, #64748b);
}
.doc-chip.more {
  color: var(--kb-accent-ink, #3f5ce6);
  background: var(--kb-accent-soft, #eef2ff);
  border-color: var(--kb-accent, #4d6bfe);
  font-weight: 600;
  cursor: default;
}
.ctx-more {
  margin-left: auto;
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
  color: var(--kb-accent-ink, #3f5ce6);
  white-space: nowrap;
  cursor: pointer;
}
.ctx-more:hover {
  text-decoration: underline;
  text-underline-offset: 3px;
}
.composer-foot {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 9px;
}
.pill-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  border-radius: 999px;
}
.pill {
  height: 30px;
  padding: 0 10px;
  border-radius: 999px;
  border: 1px solid var(--kb-accent, #4d6bfe);
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  color: var(--kb-accent-ink, #3f5ce6);
  background: var(--kb-accent-soft, #eef2ff);
  font-weight: 600;
}
.pill svg {
  width: 14px;
  height: 14px;
}
.pill .chev {
  width: 13px;
  height: 13px;
}
.pill-wrap select {
  appearance: none;
  position: absolute;
  inset: 0;
  width: 100%;
  opacity: 0;
  cursor: pointer;
}
.pill-wrap.locked .pill {
  opacity: 0.55;
}
.pill-wrap.locked,
.pill-wrap select:disabled {
  cursor: not-allowed;
}
.pill-wrap:focus-within {
  outline: 2px solid var(--kb-accent, #4d6bfe);
  outline-offset: 2px;
}
.send-btn {
  width: 32px;
  height: 32px;
  flex: none;
  margin-left: auto;
  border: 0;
  border-radius: 999px;
  background: var(--kb-sel, rgba(16, 18, 20, 0.13));
  color: var(--kb-muted, #64748b);
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: background 0.16s ease, transform 0.1s ease;
}
.send-btn svg {
  width: 16px;
  height: 16px;
}
.send-btn.on,
.send-btn.stop {
  background: var(--kb-accent, #3f5ce6);
  color: var(--kb-on-accent, #fff);
}
.send-btn.on:hover,
.send-btn.stop:hover {
  filter: brightness(1.08);
}
.send-btn.on:active,
.send-btn.stop:active {
  transform: scale(0.94);
}
.send-btn:disabled {
  cursor: not-allowed;
}
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
@media (max-width: 767px) {
  .send-btn {
    width: 40px;
    height: 40px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .composer-box,
  .doc-chip,
  .send-btn {
    transition: none;
  }
}
</style>
