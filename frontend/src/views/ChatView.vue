<template>
  <div class="chat">
    <div class="sr-only" role="status" aria-live="polite">{{ liveMessage }}</div>
    <aside class="side" :class="{ collapsed: !sidebarOpen, resizing: isResizing }" :style="{ width: sidebarOpen ? sidebarWidth + 'px' : '0px' }">
      <div class="side-inner">
        <div class="side-top">
          <button class="side-new" :disabled="!kbId" @click="newChat">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <line x1="12" y1="5" x2="12" y2="19" />
              <line x1="5" y1="12" x2="19" y2="12" />
            </svg>
            <span>新建对话</span>
          </button>
          <button
            class="side-handle"
            :aria-label="sidebarOpen ? '收起会话列表' : '展开会话列表'"
            :aria-expanded="sidebarOpen"
            @click="toggleSidebar"
          >
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <rect x="3" y="3" width="18" height="18" rx="2" />
              <line x1="9" y1="3" x2="9" y2="21" />
            </svg>
          </button>
        </div>
        <div class="side-scroll">
          <div v-if="offline" class="side-offline">
            <span>网络已断开</span>
            <button class="side-offline-link" @click="retryLoad">点击重试</button>
          </div>
          <template v-else>
            <div v-if="!visibleGroups.length && !olderGroups.length" class="chat-empty">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                <path d="M3.5 13.5H9l1.5 2.5h3L15 13.5h5.5" />
                <path d="M5.5 5h13l2 8.5V20h-17v-6.5z" />
              </svg>
              <div>暂无会话记录</div>
              <div>新建对话后将显示在这里</div>
            </div>
            <div v-for="g in visibleGroups" :key="g.label" class="group">
              <div class="group-label">{{ g.label }}</div>
              <div
                v-for="s in g.items"
                :key="s.id"
                class="session"
                :class="{ active: s.id === sessionId }"
                :title="s.title || '新对话'"
                @click="openSession(s)"
              >
                <svg class="session-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
                  <path d="M20 14.5a3 3 0 0 1-3 3H8.5L4 20.5V6a3 3 0 0 1 3-3h10a3 3 0 0 1 3 3z" />
                </svg>
                <span>{{ s.title || '新对话' }}</span>
                <el-icon class="session-remove" @click.stop="removeSession(s.id)"><Close /></el-icon>
              </div>
            </div>
            <div v-if="olderGroups.length" class="older-toggle" @click="showOlder = !showOlder">
              {{ showOlder ? '收起更早的对话' : `展开更早的对话（${olderCount} 条）` }}
            </div>
          </template>
        </div>
      </div>
      <div v-if="sidebarOpen" class="side-resizer" @mousedown.prevent="startResize" />
    </aside>
    <button v-if="!sidebarOpen" class="side-reopen" aria-label="展开会话列表" @click="toggleSidebar">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
        <rect x="3" y="3" width="18" height="18" rx="2" />
        <line x1="9" y1="3" x2="9" y2="21" />
      </svg>
    </button>
    <section class="main">
      <div class="stage" :ref="(el) => (boxRef = el as HTMLElement)">
        <div class="col stage-inner">
          <section v-if="!messages.length" class="hero">
            <span class="hero-badge">
              <BookGlyph :size="13" />
              <span>{{ kbLabel(kbId) || '知识库' }} · {{ docCountLabel }}</span>
            </span>
            <h1><span class="hero-title-inner">{{ greetingText }}</span></h1>
            <p class="hero-sub">选择知识库后提问，回答将带引用溯源</p>
            <div v-if="offline" class="offline-empty">
              <span class="offline-text">网络已断开</span>
              <button class="offline-link" @click="retryLoad">点击重试</button>
            </div>
            <ChatComposer
              v-else
              class="hero-composer"
              :model-value="question"
              :sending="sending"
              :kb-id="kbId ?? undefined"
              :send-disabled="!canSend"
              :disabled-reason="sendDisabledReason"
              :kbs="kbs"
              :docs="docCards"
              :doc-state="docState"
              :doc-total="docTotal"
              :kb-locked="sending || offline || kbSwitching || !kbs.length"
              @update:model-value="onQuestionInput"
              @send="send"
              @stop="stop"
              @change-kb="onKbChange"
              @fill-doc="fillFromDoc"
              @view-docs="goDocuments"
              @retry-docs="retryDocs"
            />
            <div v-if="heroSuggestions.length && !sending" class="sug-block hero-sug">
              <span class="sug-label">试试这样问</span>
              <button v-for="(s, si) in heroSuggestions" :key="si" class="sug-chip" @click="askSuggestion(s)">
                <span>{{ s }}</span><span class="sug-arrow">↗</span>
              </button>
            </div>
          </section>
          <div v-else class="thread">
            <div v-for="(m, i) in messages" :key="i" class="msg" :class="m.role">
              <div
                v-if="m.role === 'ASSISTANT'"
                class="avatar"
                :class="{ streaming: sending && i === messages.length - 1 }"
              >
                <BookGlyph :size="17" />
              </div>
              <div class="bubble">
                <div v-if="m.role === 'ASSISTANT'" class="who">智能知识库<span v-if="kbLabel(m.kbId)"> · {{ kbLabel(m.kbId) }}</span></div>
                <template v-if="m.role === 'ASSISTANT'">
                  <div v-if="m.optimizedQuery" class="degrade-note">已根据对话上下文将问题优化为：{{ m.optimizedQuery }}</div>
                  <div v-if="m.expandedQueries && m.expandedQueries.length > 1" class="degrade-note">已为您扩展检索多个维度</div>
                  <AnswerStream :content="m.content" />
                  <ThoughtLine
                    v-if="sending && !m.content"
                    :label="elapsedSeconds >= 15 ? '已等待较久，正在组织回答，请稍候' : '思考中'"
                    :elapsed="elapsedSeconds"
                    :font-size="14"
                    color="#3b82f6"
                  />
                </template>
                <div v-else class="plain">{{ m.content }}</div>
                <div v-if="m.refs && m.refs.length && !(m.role === 'ASSISTANT' && isNoAnswerContent(m.content))" class="refs-block">
                  <QuoteCard
                    v-for="c in m.refs || []"
                    :key="c.index + '-' + c.chunkId"
                    :item="c"
                    :kb-id="m.kbId ?? kbId"
                  />
                </div>
                <div v-if="m.role === 'ASSISTANT' && m.interrupted" class="degrade-note">已中断</div>
                <div v-if="m.role === 'ASSISTANT' && m.noAnswer" class="degrade-note">未在知识库中找到确切依据，建议换个问法或补充文档</div>
                <div v-if="m.role === 'ASSISTANT' && m.parsingDocs" class="degrade-note">该知识库有 {{ m.parsingDocs }} 份文档正在解析，完成后可重新提问</div>
                <div v-if="m.role === 'ASSISTANT' && m.noAnswer && m.suggestions && m.suggestions.length" class="sug-block">
                  <span class="sug-label">你是不是想问</span>
                  <button v-for="(s, si) in m.suggestions" :key="si" class="sug-chip" @click="askSuggestion(s, m)">
                    <span>{{ s }}</span><span class="sug-arrow">↗</span>
                  </button>
                </div>
                <div v-if="m.role === 'ASSISTANT' && m.rerankDegraded" class="degrade-note">重排服务不可用，已降级为常规顺序</div>
                <div v-if="m.role === 'ASSISTANT' && m.id" class="ops">
                  <el-button link @click="vote(m, 'LIKE')">赞</el-button>
                  <el-button link @click="vote(m, 'DISLIKE')">踩</el-button>
                  <span v-if="m.feedback">{{ m.feedback }}</span>
                  <el-tag v-if="m.cached" size="small" type="info">缓存</el-tag>
                  <span v-if="m.timings" class="timings">
                    <template v-if="m.timings.routerMs != null">路由 {{ m.timings.routerMs }}ms · </template>改写 {{ m.timings.rewriteMs || 0 }}ms · 检索 {{ m.timings.retrievalMs }}ms<template v-if="m.timings.selfRagMs > 0">（补充 {{ m.timings.selfRagMs }}ms）</template><template v-if="m.timings.embedMs != null">（向量 {{ m.timings.embedMs }} / 召回 {{ (m.timings.bm25Ms || 0) + (m.timings.knnMs || 0) }} / 重排 {{ m.timings.rerankMs || 0 }}）</template> <template v-if="m.timings.quoteMs > 0">· 引文 {{ m.timings.quoteMs }}ms </template>· 生成 {{ m.timings.generateMs }}ms · 共 {{ m.timings.totalMs }}ms
                  </span>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
      <div class="dock" :class="{ 'has-composer': messages.length }">
        <div class="col">
          <div v-if="messages.length && offline" class="banner">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
              <circle cx="12" cy="12" r="8.5" />
              <path d="M12 8v4.5M12 16h.01" />
            </svg>
            <span>网络已断开，暂时无法发送</span>
            <button @click="retryLoad">点击重试</button>
          </div>
          <ChatComposer
            v-if="messages.length"
            :model-value="question"
            :sending="sending"
            :kb-id="kbId ?? undefined"
            :send-disabled="!canSend"
            :disabled-reason="sendDisabledReason"
            :kbs="kbs"
            :docs="docCards"
            :doc-state="docState"
            :doc-total="docTotal"
            :kb-locked="sending || offline || kbSwitching || !kbs.length"
            @update:model-value="onQuestionInput"
            @send="send"
            @stop="stop"
            @change-kb="onKbChange"
            @fill-doc="fillFromDoc"
            @view-docs="goDocuments"
            @retry-docs="retryDocs"
          />
        </div>
      </div>
    </section>
    <FeedbackDialog ref="feedbackDialog" />
    <ChunkPanel />
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onDeactivated, onMounted, ref, watch } from 'vue'
import BookGlyph from '@/components/BookGlyph.vue'
import gsap from 'gsap'
import { ScrollTrigger } from 'gsap/ScrollTrigger'
gsap.registerPlugin(ScrollTrigger)
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Close } from '@element-plus/icons-vue'
import { chatApi, documentApi, kbApi, notifyOffline } from '@/api'
import { streamChat } from '@/utils/sse'
import ChatComposer from '@/components/ChatComposer.vue'
import { isNoAnswerContent } from '@/utils/answerGuard'
import { fetchSuggestionsShared } from '@/stores/suggestWarmup'

import AnswerStream from '@/components/AnswerStream.vue'
import QuoteCard from '@/components/QuoteCard.vue'
import FeedbackDialog from '@/components/FeedbackDialog.vue'
import ChunkPanel from '@/components/ChunkPanel.vue'

const route = useRoute()
const router = useRouter()
const kbs = ref<any[]>([])
const kbId = ref<number | undefined>()
const sessions = ref<any[]>([])
const sessionId = ref<number | null>(null)
const messages = ref<any[]>([])
const question = ref('')
const heroSuggestions = ref<string[]>([])
const sending = ref(false)
const box = ref<HTMLElement | null>(null)
const feedbackDialog = ref<{ open: () => Promise<{ reason?: string; note?: string } | null> } | null>(null)
type AbortWin = Window & {
  __currentAbortCtrl?: AbortController | null
  __forceAbortChat?: () => void
}
const win = window as AbortWin

async function loadKbs() {
  const res = await kbApi.list({ pageNum: 1, pageSize: 100 })
  kbs.value = res.data.list || []
  const ids = kbs.value.map((k: any) => Number(k.id)).filter(Number.isFinite)
  const queryId = Number(route.query.kbId)
  const storedId = Number(localStorage.getItem('lastKbId'))
  // 深链优先，其次上次使用、当前选中、首个知识库；无效 id 一律丢弃，避免刷新后串库
  const pick = [queryId, storedId, Number(kbId.value), ids[0]]
    .find((x): x is number => typeof x === 'number' && Number.isFinite(x) && ids.includes(x))
  if (!pick) {
    appliedKbId = undefined
    kbId.value = undefined
    return
  }
  appliedKbId = pick
  kbId.value = pick
  localStorage.setItem('lastKbId', String(pick))
  if (String(route.query.kbId ?? '') !== String(pick)) {
    router.replace({ query: { ...route.query, kbId: String(pick) } }).catch(() => {})
  }
  await Promise.allSettled([loadDocs(pick), loadSessions(pick)])
}

/** 会话列表按代次取回：快切时旧库响应晚到也不能覆盖新库 */
async function loadSessions(id?: number, epoch = kbEpoch) {
  const target = id ?? kbId.value
  if (!target) return
  const res = await chatApi.sessions(target)
  if (epoch !== kbEpoch) return
  sessions.value = res.data || []
  nextTick(staggerSessions)
}

/* 发完一句只更新当前会话，不整表重拉、不重跑入场动画 */
function touchSession(title: string) {
  const id = sessionId.value
  if (!id) return
  const now = new Date().toISOString()
  const idx = sessions.value.findIndex((s: any) => s.id === id)
  if (idx >= 0) {
    const s: any = sessions.value.splice(idx, 1)[0]
    s.updateTime = now
    if (!s.title || s.title === '新对话') s.title = title.slice(0, 20)
    sessions.value.unshift(s)
  } else {
    sessions.value.unshift({ id, kbId: kbId.value, title: title.slice(0, 20), updateTime: now, kbName: '' })
  }
}


/**
 * 切库 = 新会话事务：保存旧库工作区 → 断流 → 清空视图 → 恢复目标库工作区 → 按代次重载。
 * 消息与草稿都按库隔离；切回去原样恢复，未发送的草稿 60s 无操作后自动清空。
 */
async function onKbChange(next?: number | string | null) {
  const id = Number(next ?? kbId.value)
  const rollback = (msg?: string) => {
    kbId.value = appliedKbId
    if (msg) ElMessage.warning(msg)
  }
  if (!Number.isFinite(id) || !kbs.value.some((k: any) => Number(k.id) === id)) return rollback()
  if (id === appliedKbId) return
  if (sending.value) return rollback('请先停止生成，再切换知识库')
  if (offline.value || offlineBlock()) return rollback()
  // 不拦「切换中」的再切换：允许快切，由 kbEpoch 作废旧事务的结果，避免把用户锁在中间库
  await applyKbChange(id)
}

async function applyKbChange(id: number) {
  const prevId = appliedKbId
  const epoch = ++kbEpoch
  purgeExpiredDrafts(prevId)
  if (prevId) saveWorkspace(prevId)
  appliedKbId = id
  kbSwitching.value = true
  kbId.value = id
  try {
    abortForKbSwitch()
    sessionId.value = null
    messages.value = []
    sessions.value = []
    docCards.value = []
    docTotal.value = null
    docState.value = 'loading'
    question.value = ''
    directDocAsk = false
    restoreWorkspace(id)
    localStorage.setItem('lastKbId', String(id))
    router.replace({ query: { ...route.query, kbId: String(id) } }).catch(() => {})
    await Promise.allSettled([loadDocs(id, epoch), loadSessions(id, epoch)])
  } finally {
    if (epoch === kbEpoch) kbSwitching.value = false
  }
}

const docCards = ref<any[]>([])
const docState = ref<'idle' | 'loading' | 'ready' | 'empty' | 'error'>('idle')
/** 当前库在数据库中的真实文档数；null = 尚未取到（加载中/失败），不可当作 0 */
const docTotal = ref<number | null>(null)
const docCountLabel = computed(() => {
  if (docState.value === 'error') return '文档数量读取失败'
  if (docTotal.value == null) return docState.value === 'loading' ? '正在读取文档…' : '文档数量未知'
  if (docTotal.value === 0) return '暂无文档'
  return `${docTotal.value} 篇文档`
})

const SIDEBAR_MIN = 220
const SIDEBAR_MAX = 450
const sidebarWidth = ref(Math.min(SIDEBAR_MAX, Math.max(SIDEBAR_MIN,
  Number(localStorage.getItem('chatSidebarWidth')) || 264)))
const sidebarOpen = ref(localStorage.getItem('chatSidebarOpen') === '1')

function toggleSidebar() {
  sidebarOpen.value = !sidebarOpen.value
  localStorage.setItem('chatSidebarOpen', sidebarOpen.value ? '1' : '0')
}

const isResizing = ref(false)
let directDocAsk = false
function startResize(e: MouseEvent) {
  if (!sidebarOpen.value) return
  isResizing.value = true
  const startX = e.clientX
  const startWidth = sidebarWidth.value
  const prevSelect = document.body.style.userSelect
  document.body.style.userSelect = 'none'
  document.body.style.cursor = 'col-resize'
  const onMove = (ev: MouseEvent) => {
    if (!isResizing.value) return
    sidebarWidth.value = Math.min(SIDEBAR_MAX, Math.max(SIDEBAR_MIN, startWidth + ev.clientX - startX))
  }
  const onUp = () => {
    isResizing.value = false
    localStorage.setItem('chatSidebarWidth', String(sidebarWidth.value))
    document.body.style.userSelect = prevSelect
    document.body.style.cursor = ''
    window.removeEventListener('mousemove', onMove)
    window.removeEventListener('mouseup', onUp)
  }
  window.addEventListener('mousemove', onMove)
  window.addEventListener('mouseup', onUp)
}
const offline = ref(!navigator.onLine)
const elapsedSeconds = ref(0)
const firstTokenTimeout = ref(false)
let elapsedTimer: ReturnType<typeof setInterval> | undefined
let watchdogTimer: ReturnType<typeof setTimeout> | undefined
let slowTimer: ReturnType<typeof setTimeout> | undefined
let activeAssistant: any = null
let activePendingRefs: any[] = []
/** 文档目录也走 kbEpoch：快切时旧库响应晚到直接丢弃 */
async function loadDocs(id: number, epoch = kbEpoch) {
  if (!id) {
    docCards.value = []
    docTotal.value = null
    docState.value = 'idle'
    return
  }
  docCards.value = []
  docTotal.value = null
  docState.value = 'loading'
  try {
    const res = await documentApi.list(id, { pageNum: 1, pageSize: 6 })
    if (epoch !== kbEpoch) return
    const payload: any = res.data || {}
    // 只取首页 6 条做 chip；文档总数必须来自分页接口的 total（数据库的真实条数）
    const rows: any[] = (Array.isArray(payload) ? payload : payload.list || [])
      .filter((d: any) => !String(d.fileName || '').startsWith('qa-verified-'))
      .slice(0, 6)
    const total = Number(payload.total)
    docTotal.value = Number.isFinite(total) && total >= 0 ? total : rows.length
    docCards.value = rows
    docState.value = docTotal.value ? 'ready' : 'empty'
  } catch (e) {
    if (epoch !== kbEpoch) return
    docCards.value = []
    docTotal.value = null
    docState.value = 'error'
  }
}

/** 文档列表读取失败时由输入框内的重试 chip 触发，只重拉当前库，不改选中的知识库 */
async function retryDocs() {
  if (!kbId.value || offlineBlock()) return
  await loadDocs(kbId.value)
}

/* ═══ 按库工作区：消息快照 + 草稿（60s 未操作自动清空） ═══ */
type Workspace = {
  messages: any[]
  sessionId: number | null
  question: string
  directDocAsk: boolean
  expireAt?: number
}
const workspaces = new Map<number, Workspace>()
const DRAFT_TTL = 60_000
let draftTimer: ReturnType<typeof setTimeout> | undefined
// 代次号：文档 / 会话 / 历史 / SSE 的所有异步回调都用它判断自己是否已过期
let kbEpoch = 0
let appliedKbId: number | undefined
const kbSwitching = ref(false)
const liveMessage = ref('')

const canSend = computed(() =>
  !!kbId.value && !offline.value && !kbSwitching.value && docState.value === 'ready')
const sendDisabledReason = computed(() => {
  if (offline.value) return '网络已断开，暂时无法发送'
  if (kbSwitching.value) return '正在切换知识库，请稍候'
  if (!kbId.value) return '请先选择知识库'
  if (docState.value === 'loading' || docState.value === 'idle') return '正在读取文档，请稍候'
  if (docState.value === 'error') return '文档列表读取失败，请点击重试'
  if (docState.value === 'empty') return '当前知识库暂无文档，请先上传文档'
  return ''
})

function kbLabel(id?: number) {
  if (id == null) return ''
  const kb = kbs.value.find((k: any) => Number(k.id) === Number(id))
  return kb?.name || ''
}

/** 存纯对象数组快照：Vue 里存 DOM 节点或响应式代理都会让恢复后的引用卡/事件失效 */
function snapshotMessages() {
  return messages.value
    .filter((m: any) => !(m.role === 'ASSISTANT' && !m.content))
    .map((m: any) => ({ ...m, refs: m.refs ? [...m.refs] : [] }))
}

function saveWorkspace(id?: number) {
  if (!id) return
  const prev = workspaces.get(id)
  workspaces.set(id, {
    messages: snapshotMessages(),
    sessionId: sessionId.value,
    question: question.value,
    directDocAsk,
    expireAt: question.value.trim() ? prev?.expireAt : undefined,
  })
}

function restoreWorkspace(id?: number) {
  const ws = id ? workspaces.get(id) : undefined
  if (!ws) return
  messages.value = ws.messages.map((m: any) => ({ ...m, refs: m.refs ? [...m.refs] : [] }))
  sessionId.value = ws.sessionId
  question.value = ws.question
  directDocAsk = ws.directDocAsk
  nextTick(scrollBottom)
}

/** 只有继续输入才续 60s；切库、恢复草稿都不续命 */
function touchDraft() {
  const id = appliedKbId ?? kbId.value
  if (!id) return
  const ws = workspaces.get(id)
  if (ws) {
    ws.question = question.value
    ws.directDocAsk = directDocAsk
    ws.expireAt = Date.now() + DRAFT_TTL
  } else {
    workspaces.set(id, {
      messages: [],
      sessionId: sessionId.value,
      question: question.value,
      directDocAsk,
      expireAt: Date.now() + DRAFT_TTL,
    })
  }
  armDraftTimer()
}

function dropDraft() {
  const id = appliedKbId ?? kbId.value
  const ws = id ? workspaces.get(id) : undefined
  if (ws) {
    ws.question = ''
    ws.directDocAsk = false
    ws.expireAt = undefined
  }
  armDraftTimer()
}

function onQuestionInput(v: string) {
  question.value = v
  directDocAsk = false
  if (v.trim()) touchDraft()
  else dropDraft()
}

/** 单定时器扫描全部工作区，取最早过期点，避免按库各起一个定时器 */
function armDraftTimer() {
  clearTimeout(draftTimer)
  draftTimer = undefined
  let soonest = Infinity
  workspaces.forEach((ws) => {
    if (ws.expireAt && ws.question.trim()) soonest = Math.min(soonest, ws.expireAt)
  })
  if (!Number.isFinite(soonest)) return
  draftTimer = setTimeout(() => {
    purgeExpiredDrafts()
    armDraftTimer()
  }, Math.max(0, soonest - Date.now()) + 20)
}

function purgeExpiredDrafts(currentId = appliedKbId ?? kbId.value) {
  const now = Date.now()
  let clearedCurrent = false
  workspaces.forEach((ws, id) => {
    if (ws.expireAt && now >= ws.expireAt && ws.question.trim()) {
      ws.question = ''
      ws.directDocAsk = false
      ws.expireAt = undefined
      if (id === currentId) clearedCurrent = true
    }
  })
  if (clearedCurrent) {
    question.value = ''
    directDocAsk = false
    liveMessage.value = '未发送的草稿超过 1 分钟未操作，已自动清空'
  }
}

function goDocuments() {
  if (kbId.value) router.push(`/kb/${kbId.value}/documents`)
}

function fillFromDoc(doc: any) {
  const name = doc.title || doc.fileName || '该文档'
  question.value = `请阅读这篇文档《${name}》，说明它主要讲了什么。`
  directDocAsk = true
  touchDraft()
  nextTick(() => {
    const el = document.querySelector('.composer-box textarea') as HTMLTextAreaElement | null
    el?.focus()
  })
}

// 侧边栏会话按时间分组（DeepSeek 式：今天/昨天/7天内/30天内/更早）
const groupedSessions = computed(() => {
  const now = new Date()
  const dayStart = (d: Date) => new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime()
  const today = dayStart(now)
  const groups = [
    { label: '今天', items: [] as any[] },
    { label: '昨天', items: [] as any[] },
    { label: '7 天内', items: [] as any[] },
    { label: '30 天内', items: [] as any[] },
    { label: '更早', items: [] as any[] },
  ]
  for (const s of sessions.value) {
    const t = new Date(String(s.updateTime || s.createTime || '').replace(' ', 'T'))
    if (Number.isNaN(t.getTime())) {
      groups[4].items.push(s)
      continue
    }
    const days = Math.round((today - dayStart(t)) / 86400000)
    if (days <= 0) groups[0].items.push(s)
    else if (days === 1) groups[1].items.push(s)
    else if (days <= 7) groups[2].items.push(s)
    else if (days <= 30) groups[3].items.push(s)
    else groups[4].items.push(s)
  }
  return groups.filter((g) => g.items.length)
})

const showOlder = ref(false)
const RECENT_LABELS = ['今天', '昨天', '7 天内']
const recentGroups = computed(() => groupedSessions.value.filter((g) => RECENT_LABELS.includes(g.label)))
const olderGroups = computed(() => groupedSessions.value.filter((g) => !RECENT_LABELS.includes(g.label)))
const olderCount = computed(() => olderGroups.value.reduce((n, g) => n + g.items.length, 0))
const visibleGroups = computed(() => (showOlder.value ? groupedSessions.value : recentGroups.value))

// 动态问候：本地时钟判断时段
const greetingText = computed(() => {
  const h = new Date().getHours()
  if (h >= 0 && h < 5) return '夜深了，早点休息'
  if (h < 12) return '早上好，有什么我能帮你的吗？'
  if (h < 18) return '下午好，有什么我能帮你的吗？'
  return '晚上好，有什么我能帮你的吗？'
})

function offlineBlock(): boolean {
  if (!navigator.onLine) {
    notifyOffline()
    return true
  }
  return false
}

function newChat() {
  if (offlineBlock()) return
  question.value = ''
  dropDraft()
  sessionId.value = null
  messages.value = []
  void loadHeroSuggestions()
  nextTick(playHeroOpening)
}

async function openSession(s: any) {
  if (offlineBlock()) return
  // 会话归属库与当前库不一致时先切库，再按该会话 id 拉历史，避免引用卡跳错库
  const owner = s.kbId != null ? Number(s.kbId) : kbId.value
  if (owner && owner !== kbId.value) await applyKbChange(owner)
  const epoch = kbEpoch
  question.value = ''
  dropDraft()
  const res = await chatApi.history(s.id)
  if (epoch !== kbEpoch) return
  sessionId.value = s.id
  messages.value = (res.data || []).map((m: any) => {
    const timings = m.timings ? JSON.parse(m.timings) : undefined
    const noAnswer = m.role === 'ASSISTANT' && isNoAnswerContent(m.content)
    return {
      ...m,
      kbId: owner ?? kbId.value,
      noAnswer,
      refs: noAnswer ? [] : parseRefs(m.refs),
      timings,
      interrupted: !!timings?.interrupted,
    }
  })
  scrollBottom()
  killHistoryTriggers()
  nextTick(armHistoryReveal)
}

async function removeSession(id: number) {
  if (offlineBlock()) return
  await chatApi.deleteSession(id)
  if (sessionId.value === id) newChat()
  await loadSessions()
}

// 事件处理器持有的是 push 前的原始对象，直接改它绕过 Vue 响应式代理不触发重渲染；
// 通过代理逐字段写回（不替换对象，避免 QuoteCard/AnswerStream 卸载重建引起布局跳变）
function syncMessage(assistant: any) {
  const idx = messages.value.indexOf(assistant)
  if (idx < 0) return
  const target = messages.value[idx]
  target.content = assistant.content
  target.refs = assistant.refs
  target.id = assistant.id
  if (assistant.timings) target.timings = assistant.timings
  if (assistant.cached) target.cached = true
  if (assistant.rerankDegraded) target.rerankDegraded = true
  if (assistant.noAnswer) target.noAnswer = true
  if (assistant.interrupted) target.interrupted = true
  if (assistant.optimizedQuery) target.optimizedQuery = assistant.optimizedQuery
  if (assistant.expandedQueries) target.expandedQueries = assistant.expandedQueries
}

/* 首屏开场编排已移除（当前区域不做动画，直接呈现） */

/* 鼠标视差：光斑随指针缓慢漂移（quickTo 丝滑补间） */
let parallaxCleanup: (() => void) | null = null
function initParallax() {
  const orbs = gsap.utils.toArray<HTMLElement>('.orb')
  const xTo = orbs.map((o) => gsap.quickTo(o, 'x', { duration: 0.9, ease: 'power3.out' }))
  const yTo = orbs.map((o) => gsap.quickTo(o, 'y', { duration: 0.9, ease: 'power3.out' }))
  const onMove = (e: PointerEvent) => {
    const cx = e.clientX / window.innerWidth - 0.5
    const cy = e.clientY / window.innerHeight - 0.5
    orbs.forEach((_, i) => {
      xTo[i](cx * (i + 1) * 22)
      yTo[i](cy * (i + 1) * 16)
    })
  }
  window.addEventListener('pointermove', onMove, { passive: true })
  parallaxCleanup = () => window.removeEventListener('pointermove', onMove)
}

onMounted(() => {
  initParallax()
  win.__forceAbortChat = abortStream
  window.addEventListener('beforeunload', abortStream)
  window.addEventListener('pagehide', abortStream)
  window.addEventListener('offline', handleOffline)
  window.addEventListener('online', handleOnline)
})

/** 切库专用断流：只 abort 当前请求并清定时器；绝不调用 window.stop()，否则会连带杀掉新库请求 */
function abortForKbSwitch() {
  const ctrl = win.__currentAbortCtrl
  win.__currentAbortCtrl = null
  ctrl?.abort()
  clearInterval(elapsedTimer)
  elapsedTimer = undefined
  clearTimeout(watchdogTimer)
  watchdogTimer = undefined
  clearTimeout(slowTimer)
  slowTimer = undefined
  activePendingRefs = []
  activeAssistant = null
  userStopped = false
  firstTokenTimeout.value = false
  streamAlive = false
  sending.value = false
  elapsedSeconds.value = 0
}

/* 浏览器原生断网：0 秒响应，不等任何定时器 */
function handleOffline() {
  offline.value = true
  // 断网不清草稿：恢复网络后用户应能继续未发送的内容
  if (!sending.value) return
  const ctrl = win.__currentAbortCtrl
  win.__currentAbortCtrl = null
  ctrl?.abort()
  clearInterval(elapsedTimer)
  elapsedTimer = undefined
  clearTimeout(watchdogTimer)
  watchdogTimer = undefined
  activePendingRefs = []
  const target = activeAssistant
  if (target) {
    target.refs = []
    target.content = '（网络连接已断开，请检查网络后重试）'
    syncMessage(target)
    activeAssistant = null
  }
  sending.value = false
  ElMessage.error('网络连接已断开')
}

function handleOnline() {
  offline.value = false
}

async function retryLoad() {
  if (!navigator.onLine) {
    notifyOffline()
    return
  }
  offline.value = false
  try {
    // 知识库列表还没取到时才重拉全量；否则只按当前库重发，避免覆盖用户已选中的库
    if (!kbs.value.length) await loadKbs()
    else await Promise.allSettled([loadDocs(kbId.value as number), loadSessions()])
    ElMessage.success('已重新加载')
  } catch (e: any) {
    if (e?.message === 'offline' || e?.code === 'ERR_CANCELED') return
    ElMessage.error(e?.message || '加载失败，请稍后重试')
  }
}

let streamAlive = false

function abortStream() {
  console.log('[chat] 全局强制触发 abort, alive=', streamAlive, 'ctrl=', !!win.__currentAbortCtrl)
  clearTimeout(watchdogTimer)
  watchdogTimer = undefined
  clearInterval(elapsedTimer)
  elapsedTimer = undefined
  if (win.__currentAbortCtrl) {
    win.__currentAbortCtrl.abort()
    win.__currentAbortCtrl = null
  }
  sending.value = false
  if (!streamAlive) return
  const epoch = kbEpoch
  setTimeout(() => {
    // 切库后不再误杀新库刚发起的请求
    if (streamAlive && epoch === kbEpoch) {
      console.warn('[chat] abort ineffective, force window.stop()')
      window.stop()
      streamAlive = false
    }
  }, 300)
}

// 三条路都兜住：路由离开（最先触发）、被缓存时的 deactivated、真正卸载
onBeforeRouteLeave(abortStream)
onDeactivated(abortStream)

onBeforeUnmount(() => {
  clearTimeout(draftTimer)
  draftTimer = undefined
  parallaxCleanup?.()
  killHistoryTriggers()
  window.removeEventListener('beforeunload', abortStream)
  window.removeEventListener('pagehide', abortStream)
  window.removeEventListener('offline', handleOffline)
  window.removeEventListener('online', handleOnline)
  if (win.__forceAbortChat === abortStream) win.__forceAbortChat = undefined
  abortStream()
})

/* ═══ ScrollTrigger：上滑历史消息逐条揭示 + 侧栏会话错峰浮现 ═══ */
const boxRef = ref<HTMLElement>()
const historyTriggers: ScrollTrigger[] = []

function revealBatch(els: Element[]) {
  gsap.to(els, {
    opacity: 1,
    y: 0,
    duration: 0.7,
    stagger: 0.08,
    ease: 'power3.out',
    overwrite: true,
  })
  els.forEach((el) => el.removeAttribute('data-hist'))
}

/** 会话加载后：视口上方的历史消息预隐藏，随滚动进入视口时揭示 */
function armHistoryReveal() {
  const box = boxRef.value
  if (!box) return
  const boxTop = box.scrollTop
  const hidden = Array.from(box.querySelectorAll<HTMLElement>('.msg')).filter((el) => {
    if (el.offsetTop < boxTop - 24) {
      el.setAttribute('data-hist', '1')
      return true
    }
    return false
  })
  if (!hidden.length) return
  gsap.set(hidden, { opacity: 0, y: 28 })
  const triggers = ScrollTrigger.batch('.msg[data-hist]', {
    scroller: box,
    start: 'top bottom',
    onEnter: revealBatch,
    onEnterBack: revealBatch,
  })
  historyTriggers.push(...triggers)
}

function killHistoryTriggers() {
  historyTriggers.forEach((t) => t.kill())
  historyTriggers.length = 0
}

/** 侧栏整体协调出场：知识库选择 → 新对话 → 分组标签与会话项依次浮现 */
/**
 * 侧栏列表协调出场：分组标签与会话项依次浮现。
 * 注意：知识库下拉/新对话按钮是功能入口，不纳入动画目标——
 * gsap.from 补丁被 HMR/重渲染打断时会卡在 opacity:0 中间态导致入口消失。
 */
function staggerSessions() {
  gsap.fromTo(
    ['.group-label', '.session'],
    { y: 14, opacity: 0 },
    { y: 0, opacity: 1, duration: 0.45, stagger: 0.04, ease: 'power3.out', overwrite: true }
  )
}

async function send() {
  const text = question.value.trim()
  if (!text || !kbId.value || sending.value || !canSend.value) return
  if (offlineBlock()) return
  // 冻结发送时的知识库：切库后历史消息的引用卡仍指向原库
  const kbAtSend = kbId.value
  const epochAtSend = kbEpoch
  question.value = ''
  dropDraft()
  const docAsk = directDocAsk
  directDocAsk = false
  messages.value.push({ role: 'USER', content: text, kbId: kbAtSend })
  const assistant: any = { role: 'ASSISTANT', content: '', refs: [] as any[], id: undefined as number | undefined, kbId: kbAtSend }
  messages.value.push(assistant)
  activeAssistant = assistant
  nextTick(scrollBottom)
  sending.value = true
  streamAlive = true
  elapsedSeconds.value = 0
  activePendingRefs = []
  let typewriterBuf = ''
  let typewriterTimer: number | undefined
  let streamEnded = false
  // 开新请求前先清掉上一轮可能残留的定时器/连接，避免幽灵定时器叠加
  clearInterval(elapsedTimer)
  elapsedTimer = undefined
  clearTimeout(watchdogTimer)
  watchdogTimer = undefined
  if (win.__currentAbortCtrl) {
    win.__currentAbortCtrl.abort()
    win.__currentAbortCtrl = null
  }

  const ctrl = new AbortController()
  win.__currentAbortCtrl = ctrl

  elapsedTimer = setInterval(() => {
    elapsedSeconds.value++
  }, 1000)

  watchdogTimer = setTimeout(() => {
    if (!sending.value) return
    const pendingCtrl = win.__currentAbortCtrl
    win.__currentAbortCtrl = null
    pendingCtrl?.abort()
    clearInterval(elapsedTimer)
    elapsedTimer = undefined
    activePendingRefs = []
    assistant.refs = []
    assistant.content = '（网络已断开或AI服务超时，请重试）'
    syncMessage(assistant)
    streamEnded = true
    sending.value = false
    ElMessage.error('连接超时，请检查网络后重试')
    scrollBottom()
  }, 60_000)
  const ensureTypewriter = (target: any) => {
    if (typewriterTimer) return
    let frame = 0
    let carry = 0
    let lastTs = 0
    const tick = (ts: number) => {
      if (!lastTs) lastTs = ts
      const dt = Math.min((ts - lastTs) / 1000, 0.1)
      lastTs = ts
      const backlog = typewriterBuf.length
      if (!backlog) {
        if (streamEnded) {
          typewriterTimer = undefined
          return
        }
        typewriterTimer = requestAnimationFrame(tick)
        return
      }
      // 上游 qwen-plus 约每 270ms 一次吐 6 个字；按时间匀速吐字，把顿挫摊平
      let rate = 38
      if (backlog > 120) rate = Math.max(rate, backlog)
      else if (backlog > 40) rate = 90
      if (streamEnded && backlog < 200) rate = Math.max(rate, 220)
      carry += rate * dt
      const step = Math.floor(carry)
      if (step > 0) {
        carry -= step
        target.content += typewriterBuf.slice(0, step)
        typewriterBuf = typewriterBuf.slice(step)
        syncMessage(target)
        if (frame++ % 4 === 0) scrollBottom()
      }
      typewriterTimer = requestAnimationFrame(tick)
    }
    typewriterTimer = requestAnimationFrame(tick)
  }
  try {
    await streamChat(
      { sessionId: sessionId.value, kbId: kbAtSend, question: text, directDocAsk: docAsk },
      {
        onEvent(event, data) {
          if (epochAtSend !== kbEpoch) return
          if (event === 'meta' && data.sessionId) {
            sessionId.value = data.sessionId
            if (data.router === 'doc_search') assistant.instant = true
            if (data.router === 'doc_search') assistant.instant = true
            if (data.retrievalQuery && data.retrievalQuery !== text) {
              assistant.optimizedQuery = data.retrievalQuery
            }
            if (Array.isArray(data.expandedQueries) && data.expandedQueries.length > 1) {
              assistant.expandedQueries = data.expandedQueries
            }
          } else if (event === 'citation') {
            activePendingRefs = data || []
          } else if (event === 'delta') {
            if (assistant.instant) {
              assistant.content += data.text || ''
              syncMessage(assistant)
              scrollBottom()
            } else {
              // 入队后由 rAF 逐帧渲染，滚动也在帧内节流，这里不再逐个 token 触发重排
              typewriterBuf += data.text || ''
              ensureTypewriter(assistant)
            }
          } else if (event === 'fix') {
            // 服务端下发了定稿版本：丢弃还排在打字机队列里的原始片段，否则会把复读内容重新贴回来
            typewriterBuf = ''
            if (typewriterTimer) {
              cancelAnimationFrame(typewriterTimer)
              typewriterTimer = undefined
            }
            assistant.content = data.text || ''
            if (data.reason === 'refusal') {
              // 拒答兜底：静默替换，不弹提示
            } else if (data.reason === 'claim') {
              ElMessage.info('已移除无原文依据的内容')
            } else if (data.reason === 'citation') {
              ElMessage.info('已校正引用角标')
            } else if (data.fixed > 0) ElMessage.warning(`已自动修正 ${data.fixed} 处无效引用角标`)
            else ElMessage.success('已自动整理回答中的重复内容')
            syncMessage(assistant)
          } else if (event === 'done') {
            streamEnded = true
            assistant.id = data.messageId
            sessionId.value = data.sessionId
            // 检索无相关内容时隐藏引用区块，并给出引导提示
            if (data.noAnswer) assistant.suggestions = Array.isArray(data.suggestions) ? data.suggestions : []
            if (data.noAnswer && kbId.value) void attachParsingHint(assistant, kbId.value)
            assistant.noAnswer = !!data.noAnswer
            assistant.refs = assistant.noAnswer ? [] : activePendingRefs
            if (data.timings) assistant.timings = data.timings
            if (data.cached) assistant.cached = true
            if (data.rerankDegraded) assistant.rerankDegraded = true
            if (data.degraded) ElMessage.warning('向量检索暂不可用，本次结果来自关键词检索（BM25）模式')
            syncMessage(assistant)
          } else if (event === 'error') {
            ElMessage.error(data.message || '生成失败')
          }
        },
      },
      ctrl.signal,
    )
    if (epochAtSend !== kbEpoch) return
    touchSession(text)
  } catch (e: any) {
    if (epochAtSend !== kbEpoch) return
    if (firstTokenTimeout.value) {
      ElMessage.error('响应超时（模型服务繁忙），请重试')
      if (!assistant.content) assistant.content = '（响应超时，请重新提问）'
    } else if (e?.name !== 'AbortError' && e?.name !== 'AuthExpired') {
      ElMessage.error(e?.message || '发送失败')
    }
  } finally {
    // 资源清理无条件执行；状态写入与全局标记的接管只在代次仍有效时进行，
    // 否则旧流会把新流的 __currentAbortCtrl / sending 一起清掉。
    streamAlive = false
    clearTimeout(watchdogTimer)
    watchdogTimer = undefined
    clearInterval(elapsedTimer)
    elapsedTimer = undefined
    if (typewriterTimer) cancelAnimationFrame(typewriterTimer)
    typewriterTimer = undefined
    if (epochAtSend !== kbEpoch) {
      firstTokenTimeout.value = false
      return
    }
    activeAssistant = null
    if (!userStopped && activePendingRefs.length && !assistant.refs?.length) assistant.refs = activePendingRefs
    streamEnded = true
    if (typewriterBuf) {
      assistant.content += typewriterBuf
      typewriterBuf = ''
    }
    if (userStopped) {
      userStopped = false
      assistant.interrupted = true
      // 中断时只保留正文里真出现过的角标，避免把整批检索结果又贴回来
      const cited = new Set([...String(assistant.content).matchAll(/\[(\d{1,3})]/g)].map((m) => Number(m[1])))
      assistant.refs = activePendingRefs.filter((r: any) => cited.has(r.index))
    }
    if (!assistant.content) {
      const i = messages.value.indexOf(assistant)
      if (i >= 0) messages.value.splice(i, 1)
    }
    firstTokenTimeout.value = false
    sending.value = false
    elapsedSeconds.value = 0
    win.__currentAbortCtrl = null
    scrollBottom()
  }
}

let userStopped = false

function stop() {
  userStopped = true
  if (win.__currentAbortCtrl) {
    win.__currentAbortCtrl.abort()
    win.__currentAbortCtrl = null
    console.log('[chat] 全局强制触发 abort')
  }
}

async function vote(m: any, feedback: 'LIKE' | 'DISLIKE') {
  if (!m.id) return
  if (feedback === 'DISLIKE') {
    // 点踩时询问原因（可跳过：直接提交仍记为 DISLIKE，只是没有理由）
    const r = await feedbackDialog.value?.open()
    await chatApi.feedback(m.id, feedback, r?.reason, r?.note)
  } else {
    await chatApi.feedback(m.id, feedback)
  }
  m.feedback = feedback
  ElMessage.success(feedback === 'DISLIKE' ? '反馈已提交，感谢帮助改进回答质量' : '已提交，感谢反馈')
}

function parseRefs(raw: any) {
  if (!raw) return []
  if (Array.isArray(raw)) return raw
  try {
    return JSON.parse(raw)
  } catch {
    return []
  }
}

function scrollBottom() {
  nextTick(() => {
    // 模板把消息容器绑在 boxRef 上；box 是历史遗留的空 ref，这里两者兼容
    const el = boxRef.value || box.value
    if (el) el.scrollTop = el.scrollHeight
  })
}

async function attachParsingHint(msg: any, kb: number) {
  try {
    const res = await documentApi.list(kb, { pageNum: 1, pageSize: 200 })
    const payload: any = res.data || {}
    const rows: any[] = Array.isArray(payload) ? payload : payload.list || []
    const n = rows.filter((d: any) => d.parseStatus === 'PENDING' || d.parseStatus === 'PARSING').length
    if (n > 0) msg.parsingDocs = n
  } catch {
    // 取不到状态时不打扰用户
  }
}

async function loadHeroSuggestions() {
  const id = kbId.value
  if (!id) {
    heroSuggestions.value = []
    return
  }
  const list = await fetchSuggestionsShared(id)
  if (kbId.value !== id) return
  heroSuggestions.value = (list || []).slice(0, 4)
}

function askSuggestion(text: string, msg?: any) {
  if (!text || sending.value) return
  if (msg) msg.suggestions = []
  else heroSuggestions.value = []
  question.value = text
  void send()
}

watch(kbId, () => {
  void loadHeroSuggestions()
}, { immediate: true })

onMounted(() => {
  void loadKbs()
  nextTick(() => {
    if (!messages.value.length) playHeroOpening()
  })
})

watch(
  () => heroSuggestions.value.length,
  (n) => {
    if (!n || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
    const chips = document.querySelectorAll('.hero .sug-chip')
    if (!chips.length) return
    gsap.fromTo(chips, { autoAlpha: 0, y: 14 }, { autoAlpha: 1, y: 0, duration: 0.55, stagger: 0.06, ease: 'power2.out' })
  },
)

function playHeroOpening() {
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return
  const hero = document.querySelector('.hero')
  if (!hero) return
  const badge = hero.querySelector('.hero-badge')
  const title = hero.querySelector('.hero-title-inner')
  const sub = hero.querySelector('.hero-sub')
  const composer = hero.querySelector('.hero-composer')
  const chips = hero.querySelectorAll('.sug-chip')
  const tl = gsap.timeline()
  if (badge) tl.fromTo(badge, { autoAlpha: 0, y: 10 }, { autoAlpha: 1, y: 0, duration: 0.6, ease: 'power2.out' })
  if (title) tl.fromTo(title, { yPercent: 118, scaleY: 1.08 }, { yPercent: 0, scaleY: 1, duration: 1.05, ease: 'expo.out' }, badge ? '-=0.35' : 0)
  if (sub) tl.fromTo(sub, { autoAlpha: 0, y: 12 }, { autoAlpha: 1, y: 0, duration: 0.75, ease: 'power2.out' }, '-=0.75')
  if (composer) tl.fromTo(composer, { autoAlpha: 0, y: 26, scale: 0.985 }, { autoAlpha: 1, y: 0, scale: 1, duration: 0.85, ease: 'expo.out' }, '-=0.6')
  if (chips.length) tl.fromTo(chips, { autoAlpha: 0, y: 14 }, { autoAlpha: 1, y: 0, duration: 0.55, stagger: 0.06, ease: 'power2.out' }, '-=0.5')
  return tl
}
</script>

<style scoped>
.chat {
  position: relative;
  display: flex;
  height: 100%;
  background: var(--kb-panel, #fff);
  border-radius: 12px;
  overflow: hidden;
  box-shadow: var(--kb-shadow, 0 1px 2px rgba(16, 18, 20, 0.04));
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
.side {
  position: relative;
  flex: 0 0 auto;
  background: var(--kb-panel, #fbfbfc);
  border-right: 1px solid var(--kb-line, rgba(16, 18, 20, 0.075));
  overflow: hidden;
  transition: width 0.52s cubic-bezier(0.22, 1, 0.36, 1);
}
.side.collapsed {
  border-right-width: 0;
}
.side.resizing {
  transition: none;
}
.side.resizing {
  transition: none;
}
.side.resizing {
  transition: none;
}
.side-inner {
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  transition: opacity 0.4s ease 0.12s, transform 0.5s cubic-bezier(0.22, 1, 0.36, 1) 0.08s;
}
.side.collapsed .side-inner {
  opacity: 0;
  transform: translateX(-12px);
  transition: opacity 0.16s ease, transform 0.3s ease;
}
.side-top {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 16px;
}
.side-new {
  flex: 1;
  min-width: 0;
  height: 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  border: 0;
  border-radius: 9px;
  background: var(--kb-accent, #3b82f6);
  color: var(--kb-on-accent, #fff);
  font-size: 13px;
  font-weight: 600;
  font-family: inherit;
  cursor: pointer;
  box-shadow: 0 1px 2px rgba(16, 18, 20, 0.05);
  transition: background 0.15s ease, transform 0.1s ease;
}
.side-new:hover:not(:disabled) {
  filter: brightness(0.96);
}
.side-new > svg {
  transition: transform 0.45s cubic-bezier(0.22, 1, 0.36, 1);
}
.side-new:hover:not(:disabled) > svg {
  transform: rotate(90deg);
}
.side-new {
  transition: transform 0.18s ease, filter 0.2s ease;
}
.side-new:active:not(:disabled) {
  transform: scale(0.97);
}
.side-new:disabled {
  background: var(--kb-sel, rgba(16, 18, 20, 0.13));
  color: var(--kb-muted, #64748b);
  box-shadow: none;
  cursor: not-allowed;
}
.side-new svg {
  width: 15px;
  height: 15px;
}
.side-handle {
  flex: 0 0 36px;
  height: 36px;
  display: grid;
  place-items: center;
  padding: 0;
  border: 1px solid var(--kb-line, rgba(16, 18, 20, 0.13));
  border-radius: 9px;
  background: transparent;
  color: var(--kb-ink-2, #475569);
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease, border-color 0.15s ease;
}
.side-handle:hover {
  color: var(--kb-accent-ink, #3f5ce6);
  border-color: var(--kb-accent, #4d6bfe);
  background: var(--kb-accent-soft, #eef2ff);
}
.side-handle svg {
  width: 16px;
  height: 16px;
}
.side-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 8px 16px;
}
.side-offline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 8px;
  font-size: 12px;
  color: var(--kb-ink-2, #475569);
}
.side-offline-link {
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
  color: var(--kb-accent-ink, #3f5ce6);
  cursor: pointer;
}
.side-offline-link:hover {
  text-decoration: underline;
}
.chat-empty {
  padding: 32px 12px;
  text-align: center;
  color: var(--kb-muted, #64748b);
  font-size: 13px;
  line-height: 1.9;
}
.chat-empty svg {
  width: 28px;
  height: 28px;
  margin-bottom: 8px;
  color: var(--kb-faint, #64748b);
}
.older-toggle {
  margin: 8px 0;
  padding: 8px 12px;
  border-radius: 8px;
  background: var(--kb-hover, rgba(255, 255, 255, 0.06));
  color: var(--kb-ink-2, #94a3b8);
  font-size: 13px;
  cursor: pointer;
  text-align: center;
}
.older-toggle:hover {
  background: var(--kb-accent-soft, rgba(64, 158, 255, 0.12));
  color: var(--kb-accent-ink, #409eff);
}
.group-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--kb-faint, #64748b);
  padding: 14px 8px 6px;
}
.session {
  width: 100%;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px;
  border-radius: 9px;
  color: var(--kb-ink-2, #42484f);
  font-size: 13px;
  line-height: 1.5;
  cursor: pointer;
  transition: background 0.13s ease, color 0.13s ease;
}
.session span {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.session-icon {
  width: 15px;
  height: 15px;
  flex: none;
  color: var(--kb-faint, #64748b);
}
.session .session-remove {
  flex: none;
  color: var(--kb-faint, #64748b);
  opacity: 0;
  transition: opacity 0.15s ease, color 0.15s ease;
}
.session:hover {
  background: var(--kb-hover, rgba(16, 18, 20, 0.045));
  color: var(--kb-ink, #101214);
}
.session:hover .session-remove,
.session:focus-within .session-remove {
  opacity: 1;
}
.session .session-remove:hover {
  color: var(--kb-danger, #a02424);
}
.session.active {
  background: var(--kb-accent-soft, #eef2ff);
  color: var(--kb-accent-ink, #3f5ce6);
  font-weight: 600;
}
.session.active .session-icon {
  color: var(--kb-accent-ink, #3f5ce6);
}
.side-resizer {
  position: absolute;
  top: 0;
  right: 0;
  width: 8px;
  height: 100%;
  cursor: col-resize;
  z-index: 5;
}
.side-resizer::after {
  content: '';
  position: absolute;
  top: 0;
  right: 0;
  width: 2px;
  height: 100%;
  background: transparent;
  transition: background 0.15s ease;
}
.side-resizer:hover::after {
  background: var(--kb-line-strong, #dbe3ef);
}
.side-reopen {
  position: absolute;
  left: 12px;
  top: 12px;
  z-index: 12;
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border: 1px solid var(--kb-line, rgba(16, 18, 20, 0.13));
  border-radius: 9px;
  background: var(--kb-panel, #fff);
  color: var(--kb-ink-2, #475569);
  cursor: pointer;
  box-shadow: var(--kb-shadow, 0 1px 2px rgba(16, 18, 20, 0.05));
}
.side-reopen:hover {
  color: var(--kb-accent-ink, #3f5ce6);
  border-color: var(--kb-accent, #4d6bfe);
}
.side-reopen svg {
  width: 16px;
  height: 16px;
}
.main {
  position: relative;
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--kb-bg, #f7f7f8);
}
.main::before {
  content: '';
  position: absolute;
  inset: 0 0 auto;
  height: 340px;
  background: radial-gradient(720px 300px at 50% -140px, rgba(77, 107, 254, 0.075), transparent 70%);
  pointer-events: none;
  z-index: 0;
}
.col {
  width: 100%;
  max-width: 720px;
  margin-inline: auto;
  padding-inline: 20px;
  position: relative;
  z-index: 1;
}
.stage {
  flex: 1;
  min-height: 0;
  /* 与 v3 一致：stage 必须是 flex 列容器，stage-inner 的 flex:1 才能撑满高度，
     hero 的 margin:auto 0 才会把欢迎语 + 输入框垂直居中；缺这两行内容会贴在顶部 */
  display: flex;
  flex-direction: column;
  overflow-y: auto;
  position: relative;
  z-index: 1;
}
.stage-inner {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-height: 0;
}
.hero {
  margin: auto 0;
  padding: 32px 0 8px;
}
.hero-badge {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 26px;
  padding: 0 10px 0 8px;
  border-radius: 999px;
  background: var(--kb-panel, #fff);
  border: 1px solid var(--kb-line, rgba(16, 18, 20, 0.075));
  box-shadow: var(--kb-shadow, 0 1px 2px rgba(16, 18, 20, 0.05));
  font-size: 12px;
  color: var(--kb-ink-2, #475569);
  margin-bottom: 18px;
}
.hero-badge svg {
  width: 13px;
  height: 13px;
  color: var(--kb-accent-ink, #3f5ce6);
}
.hero h1 {
  margin: 0 0 8px;
  font-size: 27px;
  line-height: 1.25;
  font-weight: 600;
  letter-spacing: -0.022em;
  color: var(--kb-ink, #101214);
  overflow: hidden;
}
.hero-title-inner {
  display: block;
  will-change: transform;
}
@media (prefers-reduced-motion: reduce) {
  .side,
  .side-inner,
  .side-new,
  .side-new > svg {
    transition: none !important;
  }
}
.hero-sub {
  margin: 0 0 24px;
  font-size: 14px;
  color: var(--kb-muted, #475569);
  line-height: 1.7;
}
.hero-composer {
  width: 100%;
}
.offline-empty {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 14px;
  border: 1px solid var(--kb-danger, #a02424);
  border-radius: 12px;
  background: var(--kb-danger-soft, #fdf2f2);
  color: var(--kb-danger, #a02424);
  font-size: 13px;
}
.offline-link {
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  font-size: 13px;
  font-weight: 600;
  color: var(--kb-danger, #a02424);
  text-decoration: underline;
  text-underline-offset: 3px;
  cursor: pointer;
}
.thread {
  padding: 26px 0 8px;
  display: flex;
  flex-direction: column;
  gap: 26px;
}
.msg {
  display: flex;
  gap: 14px;
  animation: rise 0.32s cubic-bezier(0.2, 0.7, 0.3, 1) both;
}
@keyframes rise {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}
.msg.USER {
  justify-content: flex-end;
}
.avatar {
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 9px;
  background: var(--kb-accent-soft, rgba(140, 164, 196, 0.14));
  color: var(--kb-accent-ink, #a9c0da);
  display: grid;
  place-items: center;
  margin-top: 4px;
}
.avatar svg {
  width: 18px;
  height: 18px;
}
.avatar.streaming {
  animation: avatar-breathe 2.4s ease-in-out infinite;
}
@keyframes avatar-breathe {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.62;
  }
}
@media (prefers-reduced-motion: reduce) {
  .avatar.streaming {
    animation: none;
  }
}
.avatar.streaming {
  animation: avatar-breathe 2.4s ease-in-out infinite;
}
@keyframes avatar-breathe {
  0%,
  100% {
    opacity: 1;
  }
  50% {
    opacity: 0.62;
  }
}
@media (prefers-reduced-motion: reduce) {
  .avatar.streaming {
    animation: none;
  }
}
.bubble {
  max-width: min(85%, 660px);
  min-width: 0;
  font-size: 15px;
  line-height: 1.82;
  color: var(--kb-ink, #101214);
  overflow-wrap: anywhere;
}
.msg.USER .bubble {
  max-width: min(84%, 560px);
  padding: 10px 15px;
  border-radius: 16px 16px 6px 16px;
  background: var(--kb-accent, #3b82f6);
  color: var(--kb-on-accent, #fff);
}
.msg.ASSISTANT .bubble {
  padding: 0;
  max-width: 100%;
  flex: 1;
}
.who {
  font-size: 12px;
  color: var(--kb-muted, #64748b);
  margin-bottom: 4px;
}
.plain {
  white-space: pre-wrap;
}
.refs-block {
  margin-top: 12px;
  display: flex;
  flex-direction: column;
}
.refs-block > :last-child {
  margin-bottom: 0;
}
.ops {
  margin-top: 10px;
  color: var(--kb-muted, #64748b);
  font-size: 12px;
  display: flex;
  gap: 8px;
  align-items: center;
  flex-wrap: wrap;
}
.degrade-note {
  margin-top: 6px;
  font-size: 12px;
  color: var(--kb-muted, #64748b);
}
.sug-block {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin-top: 10px;
}
.hero-sug {
  margin-top: 22px;
  align-self: center;
}
.sug-label {
  font-size: 12px;
  color: var(--kb-muted, #64748b);
}
.sug-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  padding: 9px 14px;
  border: 1px solid transparent;
  border-radius: 12px;
  background: var(--kb-hover, #f1f5f9);
  color: var(--kb-ink, #1e293b);
  font-size: 13px;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.18s ease, background 0.18s ease;
}
.sug-chip:hover {
  border-color: var(--kb-accent, #3b82f6);
  background: var(--kb-panel, #fff);
}
.sug-arrow {
  font-size: 11px;
  opacity: 0.45;
}
.timings {
  color: var(--kb-faint, #64748b);
  font-size: 12px;
  margin-left: 8px;
}
.dock {
  flex: none;
  position: relative;
  z-index: 2;
  padding: 0;
}
.dock.has-composer {
  padding: 10px 0 16px;
  background: linear-gradient(to top, var(--kb-bg, #f7f7f8) 62%, transparent);
}
.banner {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 0 0 10px;
  padding: 10px 12px 10px 14px;
  border-radius: 12px;
  background: var(--kb-danger-soft, #fdf2f2);
  border: 1px solid var(--kb-danger, #a02424);
  color: var(--kb-danger, #a02424);
  font-size: 13px;
}
.banner svg {
  width: 16px;
  height: 16px;
  flex: none;
}
.banner button {
  margin-left: auto;
  border: 0;
  background: transparent;
  padding: 0;
  font-family: inherit;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--kb-danger, #a02424);
  text-decoration: underline;
  text-underline-offset: 3px;
  cursor: pointer;
}
@media (max-width: 1279px) {
  .side {
    position: absolute;
    left: 0;
    top: 0;
    bottom: 0;
    z-index: 22;
    transform: translateX(-100%);
    box-shadow: 0 12px 40px -12px rgba(16, 18, 20, 0.22);
  }
  .side:not(.collapsed) {
    transform: none;
  }
  .side-reopen {
    left: 12px;
  }
}
@media (max-width: 1023px) {
  .col {
    padding-inline: 12px;
  }
}
@media (max-width: 767px) {
  .hero {
    padding: 24px 0 16px;
  }
  .hero h1 {
    font-size: 22px;
  }
  .hero-sub {
    margin-bottom: 16px;
  }
  .banner {
    font-size: 12px;
  }
}
@media (prefers-reduced-motion: reduce) {
  .msg,
  .side,
  .side-new,
  .side-handle,
  .session {
    animation: none;
    transition: none;
  }
}
</style>
