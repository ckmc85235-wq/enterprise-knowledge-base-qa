/**
 * 分块原文面板：模块级单例状态（全局唯一一份面板，杜绝多实例叠加）。
 * QuoteCard 只调用 openChunkPanel() 打开；面板 DOM 由 <ChunkPanel /> 组件（全局挂载一次）渲染。
 */
import { nextTick, reactive, ref } from 'vue'

export const chunkPanel = reactive({
  visible: false,
  title: '' as string,
  kbId: undefined as number | undefined,
  documentId: undefined as number | undefined,
  chunkId: undefined as number | undefined,
})

export const chunkPanelChunks = ref<any[]>([])
export const chunkPanelLoading = ref(false)
export const chunkPanelLoadedDoc = ref<number | null>(null)

// 确定性定位：querySelector 找 .current 元素，手动计算列表 scrollTop（不依赖 ref 回调，按钮点击必定生效）
function scrollToCurrentQuery() {
  const el = document.querySelector('.chunk-panel .chunk-item.current') as HTMLElement | null
  const list = document.querySelector('.chunk-panel .chunks-list') as HTMLElement | null
  if (!el || !list) return
  // 视口绝对坐标计算 delta——不受 offsetParent/嵌套滚动/transform 影响
  const elRect = el.getBoundingClientRect()
  const listRect = list.getBoundingClientRect()
  if (listRect.height === 0) return
  const delta = elRect.top + elRect.height / 2 - (listRect.top + listRect.height / 2)
  if (Math.abs(delta) < 2) return // 已居中
  list.scrollTo({ top: list.scrollTop + delta, behavior: 'smooth' })
}

export function locateCurrentChunk() {
  scrollToCurrentQuery()
}

export function closeChunkPanel() {
  chunkPanel.visible = false
}

export async function openChunkPanel(opts: {
  title: string
  kbId?: number
  documentId?: number
  chunkId?: number
}) {
  chunkPanel.visible = true
  chunkPanel.title = opts.title
  chunkPanel.chunkId = opts.chunkId
  // 同文档复用已加载分块；不同文档清空重载
  if (chunkPanelLoadedDoc.value !== opts.documentId) {
    chunkPanel.kbId = opts.kbId
    chunkPanel.documentId = opts.documentId
    chunkPanelChunks.value = []
    chunkPanelLoadedDoc.value = null
    await loadPanelChunks()
  }
  await nextTick()
  scrollToCurrentQuery()
  // 滑入 transition（0.35s）结束后补偿一次
  setTimeout(scrollToCurrentQuery, 400)
}

async function loadPanelChunks() {
  if (chunkPanelLoading.value || !chunkPanel.kbId || !chunkPanel.documentId) return
  chunkPanelLoading.value = true
  try {
    const { documentApi } = await import('@/api')
    const res = await documentApi.chunks(chunkPanel.kbId, chunkPanel.documentId)
    chunkPanelChunks.value = res.data || []
    chunkPanelLoadedDoc.value = chunkPanel.documentId
    await nextTick()
    scrollToCurrentQuery()
  } finally {
    chunkPanelLoading.value = false
  }
}
