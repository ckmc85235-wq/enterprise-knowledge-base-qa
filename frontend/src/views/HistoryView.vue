<template>
  <div class="history">
    <div class="toolbar">
      <span class="title">提问历史</span>
      <div style="display: flex; gap: 8px; align-items: center">
        <el-select
          v-model="filterKbId"
          placeholder="全部知识库"
          clearable
          style="width: 200px"
          @change="loadSessions"
        >
          <el-option v-for="kb in kbOptions" :key="kb.id" :label="kb.name" :value="kb.id" />
        </el-select>
        <el-input
          v-model="keyword"
          placeholder="搜索会话标题..."
          clearable
          style="width: 220px"
          :prefix-icon="Search"
        />
        <span class="count">共 {{ filteredSessions.length }} 个会话</span>
      </div>
    </div>

    <div class="body">
      <aside class="sessions">
        <el-empty v-if="!filteredSessions.length" description="没有提问记录" :image-size="80" />
        <div v-if="olderSessions.length" class="older-toggle" @click="toggleOlder">
          {{ showOlder ? '收起更早的对话' : `展开更早的对话（${olderSessions.length} 条）` }}
        </div>
        <div
          v-for="s in filteredSessions"
          :key="s.id"
          class="session"
          :class="{ active: s.id === currentId }"
          @click="selectSession(s)"
        >
          <div class="s-title">{{ s.title || '新对话' }}</div>
          <div class="s-meta">
            <span>{{ s.kbName || '未知知识库' }}</span>
            <span>{{ formatTime(s.updateTime) }}</span>
          </div>
          <el-icon class="s-del" @click.stop="removeSession(s.id)"><Close /></el-icon>
        </div>
      </aside>

      <section class="detail">
        <el-empty v-if="!messages.length" description="选择左侧会话查看提问记录" :image-size="100" />
        <template v-else>
          <div class="head-info">
            <span>{{ currentSession?.title }}</span>
            <span class="kb-tag">{{ currentSession?.kbName }}</span>
            <span class="readonly-tip">只读记录</span>
          </div>
          <div class="messages">
            <div v-for="(m, i) in messages" :key="i" class="msg" :class="m.role">
              <div class="bubble">
                <AnswerStream v-if="m.role === 'ASSISTANT'" :content="m.content" />
                <div v-else class="plain">{{ m.content }}</div>
                <div
                  v-if="m.refs && m.refs.length && !(m.role === 'ASSISTANT' && isNoAnswerContent(m.content))"
                  class="refs-block"
                >
                  <QuoteCard
                    v-for="c in m.refs || []"
                    :key="c.index + '-' + c.chunkId"
                    :item="c"
                    :kb-id="currentSession?.kbId"
                  />
                </div>
                <div v-if="m.role === 'ASSISTANT' && m.id" class="ops">
                  <span class="fb">{{ m.feedback === 'LIKE' ? '👍 已赞' : m.feedback === 'DISLIKE' ? '👎 已踩' : '' }}</span>
                  <span v-if="m.timings" class="timings">
                    检索 {{ m.timings.retrievalMs }}ms · 生成 {{ m.timings.generateMs }}ms · 共 {{ m.timings.totalMs }}ms
                  </span>
                </div>
              </div>
            </div>
          </div>
        </template>
      </section>
    </div>
    <ChunkPanel />
</div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Close, Search } from '@element-plus/icons-vue'
import { chatApi, kbApi } from '@/api'
import AnswerStream from '@/components/AnswerStream.vue'
import QuoteCard from '@/components/QuoteCard.vue'
import ChunkPanel from '@/components/ChunkPanel.vue'
import { isNoAnswerContent } from '@/utils/answerGuard'

const kbOptions = ref<any[]>([])
const filterKbId = ref<number>()
const keyword = ref('')
const sessions = ref<any[]>([])
const currentId = ref<number>()
const currentSession = computed(() => sessions.value.find((s) => s.id === currentId.value))
const messages = ref<any[]>([])

const CUT_DAYS = 7
const showOlder = ref(false)
const recentSessions = computed(() => {
  const cut = Date.now() - CUT_DAYS * 86400000
  return sessions.value.filter((s) => new Date(s.updateTime).getTime() >= cut)
})
const olderSessions = computed(() => {
  const recentIds = new Set(recentSessions.value.map((s) => s.id))
  return sessions.value.filter((s) => !recentIds.has(s.id))
})

async function toggleOlder() {
  showOlder.value = !showOlder.value
  await loadSessions()
}

async function loadSessions() {
  const res = await chatApi.sessions(filterKbId.value || undefined, showOlder.value ? undefined : CUT_DAYS)
  sessions.value = res.data || []
  if (!sessions.value.some((s) => s.id === currentId.value)) {
    currentId.value = undefined
    messages.value = []
  }
  // 首次进入或当前会话已被删除时，自动选中第一条，避免右侧空白
  if (!currentId.value && filteredSessions.value.length) {
    await selectSession(filteredSessions.value[0])
  }
}

async function selectSession(s: any) {
  currentId.value = s.id
  const res = await chatApi.history(s.id)
  messages.value = (res.data || []).map((m: any) => ({
    ...m,
    refs: m.role === 'ASSISTANT' && isNoAnswerContent(m.content) ? [] : parseRefs(m.refs),
    timings: m.timings ? JSON.parse(m.timings) : null,
  }))
}

async function removeSession(id: number) {
  try {
    await ElMessageBox.confirm('删除该会话记录？删除后不可恢复。', '确认', { type: 'warning' })
  } catch {
    return
  }
  await chatApi.deleteSession(id)
  ElMessage.success('已删除')
  await loadSessions()
}

const baseSessions = computed(() => (showOlder.value ? sessions.value : recentSessions.value))
const filteredSessions = computed(() =>
  keyword.value.trim()
    ? sessions.value.filter((s) => (s.title || '').includes(keyword.value.trim()))
    : baseSessions.value
)

function parseRefs(raw: any) {
  if (!raw) return []
  if (Array.isArray(raw)) return raw
  try {
    return JSON.parse(raw)
  } catch {
    return []
  }
}

function formatTime(t: string) {
  return t ? t.slice(5, 16).replace('T', ' ') : ''
}

onMounted(async () => {
  const res = await kbApi.list({ pageNum: 1, pageSize: 100 })
  kbOptions.value = res.data.list || []
  await loadSessions()
})
</script>

<style scoped>
.history {
  background: var(--kb-panel, #fff);
  border-radius: 12px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  height: calc(100vh - 140px);
}
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 16px;
  border-bottom: 1px solid var(--kb-line, #e2e8f0);
}
.title {
  font-weight: 600;
}
.count {
  color: var(--kb-faint, #94a3b8);
  font-size: 13px;
}
.body {
  flex: 1;
  display: flex;
  min-height: 0;
}
.sessions {
  width: 320px;
  border-right: 1px solid var(--kb-line, #e2e8f0);
  overflow: auto;
  padding: 8px;
}
.session {
  position: relative;
  padding: 10px 12px;
  border-radius: 8px;
  cursor: pointer;
  margin-bottom: 4px;
}
.session:hover {
  background: var(--kb-hover, #f1f5f9);
}
.session.active {
  background: var(--kb-accent-soft, #eff6ff);
}
.s-title {
  font-size: 14px;
  color: var(--kb-ink, #0f172a);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding-right: 20px;
}
.s-meta {
  display: flex;
  justify-content: space-between;
  font-size: 12px;
  color: var(--kb-faint, #94a3b8);
  margin-top: 4px;
}
.s-del {
  position: absolute;
  right: 8px;
  top: 10px;
  color: var(--kb-line-strong, #cbd5e1);
}
.s-del:hover {
  color: #ef4444;
}
.detail {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.head-info {
  padding: 12px 20px;
  border-bottom: 1px solid var(--kb-line, #e2e8f0);
  display: flex;
  align-items: center;
  gap: 10px;
  font-weight: 600;
}
.kb-tag {
  font-size: 12px;
  color: var(--kb-accent-ink, #2563eb);
  background: var(--kb-accent-soft, #eff6ff);
  padding: 2px 8px;
  border-radius: 10px;
  font-weight: normal;
}
.readonly-tip {
  font-size: 12px;
  color: var(--kb-faint, #94a3b8);
  font-weight: normal;
  margin-left: auto;
}
.messages {
  flex: 1;
  overflow: auto;
  padding: 16px 20px;
}
.msg {
  display: flex;
  margin-bottom: 16px;
}
.msg.USER {
  justify-content: flex-end;
}
.bubble {
  max-width: 760px;
  padding: 10px 14px;
  border-radius: 12px;
  background: var(--kb-hover, #f8fafc);
}
.msg.USER .bubble {
  background: var(--kb-accent-soft, #dbeafe);
}
.plain {
  white-space: pre-wrap;
}
.refs-block {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ops {
  margin-top: 6px;
  color: var(--kb-muted, #64748b);
  display: flex;
  gap: 8px;
  align-items: center;
}
.fb {
  font-size: 13px;
}
.timings {
  color: var(--kb-faint, #94a3b8);
  font-size: 12px;
}
.older-toggle {
  margin: 8px 0;
  padding: 8px 12px;
  border-radius: 8px;
  background: var(--kb-hover, #f5f7fa);
  color: var(--kb-ink-2, #606266);
  font-size: 13px;
  cursor: pointer;
  text-align: center;
}
.older-toggle:hover {
  background: var(--kb-accent-soft, #ecf5ff);
  color: var(--kb-accent-ink, #409eff);
}
</style>
