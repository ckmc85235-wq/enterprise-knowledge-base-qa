<template>
  <div>
    <div class="toolbar">
      <div>
        <el-button @click="router.push('/kb')">返回知识库</el-button>
        <span class="title">文档管理 #{{ kbId }}</span>
      </div>
      <el-upload v-if="canEdit" :show-file-list="false" :http-request="upload" accept=".pdf,.doc,.docx,.txt,.md,.csv,.xlsx,.pptx">
        <el-button type="primary">上传文档</el-button>
      </el-upload>
      <el-upload v-if="canEdit" :show-file-list="false" :http-request="ocrUpload" accept=".pdf">
        <el-button>扫描件 OCR</el-button>
      </el-upload>
    </div>
    <el-table :data="list" v-loading="loading" border>
      <el-table-column label="标题" min-width="180">
        <template #default="{ row }">
          <span>{{ row.title }}</span>
          <el-tag v-if="isSediment(row)" size="small" type="info" class="sediment-tag">点赞沉淀</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="fileType" label="类型" width="90" />
      <el-table-column label="大小" width="100">
        <template #default="{ row }">{{ formatSize(row.fileSize) }}</template>
      </el-table-column>
      <el-table-column label="解析状态" width="120">
        <template #default="{ row }">
          <el-tag :type="statusType(row.parseStatus)">{{ statusText(row.parseStatus) }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="分块" width="150">
        <template #default="{ row }">
          <span :class="{ warn: chunkHealth(row) }">{{ row.chunkCount ?? 0 }}</span>
          <el-tag v-if="chunkHealth(row)" size="small" type="warning" class="health-tag">短块多</el-tag>
          <el-tooltip
            v-if="row.avgChunkLen"
            :content="`均长 ${row.avgChunkLen} 字，短块 ${((Number(row.smallChunkRatio) || 0) * 100).toFixed(1)}%`"
          >
            <span class="health-hint">?</span>
          </el-tooltip>
        </template>
      </el-table-column>
      <el-table-column label="耗时" width="90">
        <template #default="{ row }">{{ row.lastCostMs ? row.lastCostMs + ' ms' : '-' }}</template>
      </el-table-column>
      <el-table-column prop="parseError" label="错误" min-width="160" show-overflow-tooltip />
      <el-table-column label="操作" width="260">
        <template #default="{ row }">
          <el-button link type="primary" @click="preview(row)">分块</el-button>
          <el-button link type="primary" @click="showLogs(row)">日志</el-button>
          <el-button v-if="canEdit" link @click="reparse(row)">重解析</el-button>
          <el-button v-if="canEdit" link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-drawer v-model="logDrawer" title="解析日志" size="60%">
      <el-table :data="logs" border>
        <el-table-column prop="createTime" label="时间" width="160" />
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag :type="row.status === 'FAILED' ? 'danger' : row.status === 'PARSED' ? 'success' : 'warning'">{{ statusText(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="下载" width="80">
          <template #default="{ row }">{{ row.downloadMs }} ms</template>
        </el-table-column>
        <el-table-column label="解析" width="80">
          <template #default="{ row }">{{ row.parseMs }} ms</template>
        </el-table-column>
        <el-table-column label="分块" width="80">
          <template #default="{ row }">{{ row.chunkMs }} ms</template>
        </el-table-column>
        <el-table-column label="向量" width="80">
          <template #default="{ row }">{{ row.embedMs }} ms</template>
        </el-table-column>
        <el-table-column label="入库" width="80">
          <template #default="{ row }">{{ row.storeDbMs }} ms</template>
        </el-table-column>
        <el-table-column label="索引" width="80">
          <template #default="{ row }">{{ row.storeIndexMs }} ms</template>
        </el-table-column>
        <el-table-column label="总计" width="90">
          <template #default="{ row }">{{ row.totalMs }} ms</template>
        </el-table-column>
        <el-table-column prop="chunkCount" label="分块数" width="80" />
        <el-table-column prop="errorMessage" label="错误" min-width="160" show-overflow-tooltip />
      </el-table>
    </el-drawer>

    <el-drawer v-model="drawer" title="分块预览" size="50%">
      <el-empty v-if="!chunks.length" description="还没有分块" />
      <div v-for="chunk in chunks" :key="chunk.id" :class="['chunk', { highlight: chunk.id === highlightId }]">
        <div class="meta">
          #{{ chunk.chunkIndex }}
          <span v-if="chunk.pageNo"> · 第 {{ chunk.pageNo }} 页</span>
          <span v-if="chunk.heading"> · {{ chunk.heading }}</span>
          <span> · {{ chunk.charCount }} 字</span>
        </div>
        <div class="content">{{ chunk.content }}</div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import type { UploadRequestOptions } from 'element-plus'
import { documentApi, kbApi } from '@/api'

const route = useRoute()
const router = useRouter()
const highlightId = ref<number>()

// 从引用卡「定位到原文」跳转：自动打开该文档分块抽屉并高亮目标分块
async function openFromQuery() {
  const docId = Number(route.query.docId)
  if (!docId) return
  try {
    const res = await documentApi.chunks(kbId.value, docId)
    chunks.value = res.data || []
    drawer.value = true
    const chunkId = Number(route.query.chunkId)
    if (chunkId && chunks.value.some((c) => c.id === chunkId)) {
      highlightId.value = chunkId
      await nextTick()
      const el = document.querySelector('.chunk.highlight')
      el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
    }
  } finally {
    router.replace({ query: {} })
  }
}
const kbId = computed(() => Number(route.params.kbId))
const myRole = ref('')
const canEdit = computed(() => ['OWNER', 'ADMIN', 'KB_ADMIN', 'EDITOR'].includes(myRole.value))
const loading = ref(false)
const list = ref<any[]>([])
const drawer = ref(false)
const chunks = ref<any[]>([])
const logDrawer = ref(false)
const logs = ref<any[]>([])
let timer: number | undefined

const prevStatus: Record<number, string> = {}

async function load() {
  loading.value = true
  try {
    try {
      const d = await kbApi.detail(kbId.value)
      myRole.value = d.data.myRole || ''
    } catch (e) {
      myRole.value = ''
    }
    const res = await documentApi.list(kbId.value, { pageNum: 1, pageSize: 50 })
    const next = res.data.list || []
    for (const doc of next) {
      const before = prevStatus[doc.id]
      if (before && before !== 'PARSED' && doc.parseStatus === 'PARSED') {
        ElMessage.success(`文档「${doc.title}」解析完成`)
      }
      if (before && before !== 'FAILED' && doc.parseStatus === 'FAILED') {
        ElMessage.error(`文档「${doc.title}」解析失败${doc.parseError ? '：' + doc.parseError : ''}`)
      }
      prevStatus[doc.id] = doc.parseStatus
    }
    list.value = next
  } finally {
    loading.value = false
  }
}

async function upload(options: UploadRequestOptions) {
  await documentApi.upload(kbId.value, options.file as File)
  ElMessage.success('已上传，正在解析')
  load()
}

async function ocrUpload(options: UploadRequestOptions) {
  await documentApi.ocrUpload(kbId.value, options.file as File)
  ElMessage.success('已提交 OCR，逐页识别完成后自动解析，可在列表查看进度')
  load()
}

async function preview(row: any) {
  const res = await documentApi.chunks(kbId.value, row.id)
  chunks.value = res.data || []
  drawer.value = true
}

async function showLogs(row: any) {
  const res = await documentApi.parseLogs(kbId.value, row.id)
  logs.value = res.data || []
  logDrawer.value = true
}

async function reparse(row: any) {
  await documentApi.reparse(kbId.value, row.id)
  ElMessage.success('已重新排队')
  load()
}

async function remove(row: any) {
  try {
    await ElMessageBox.confirm(`删除「${row.title}」？`, '确认')
  } catch {
    return
  }
  await documentApi.delete(kbId.value, row.id)
  load()
}

function statusText(status: string) {
  const map: Record<string, string> = {
    PARSED: '已解析',
    PARSING: '解析中',
    UPLOADED: '待解析',
    FAILED: '解析失败',
    TRUNCATED: '部分解析',
  }
  return map[status] || status
}

function statusType(status: string) {
  if (status === 'PARSED') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'PARSING') return 'warning'
  if (status === 'TRUNCATED') return 'warning'
  return 'info'
}

function isSediment(row: any) {
  return String(row?.fileName || '').startsWith('qa-verified-')
}

function formatSize(size?: number) {
  if (!size) return '-'
  if (size < 1024) return `${size} B`
  if (size < 1024 * 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${(size / 1024 / 1024).toFixed(1)} MB`
}

onMounted(async () => {
  load()
  await openFromQuery()
  timer = window.setInterval(() => {
    if (list.value.some((d) => d.parseStatus === 'UPLOADED' || d.parseStatus === 'PARSING')) {
      load()
    }
  }, 3000)
})

onUnmounted(() => {
  if (timer) window.clearInterval(timer)
})

function chunkHealth(row: any): boolean {
  // 只按短块占比告警：笔记类文档天然偏长（均长 400+），按均长告警会长期误报
  return Number(row.smallChunkRatio ?? 0) > 0.2
}
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.title {
  margin-left: 12px;
  font-weight: 600;
}
.chunk.highlight {
  border-color: var(--kb-accent, #3b82f6);
  background: var(--kb-accent-soft, #eff6ff);
}
.chunk {
  border-bottom: 1px solid var(--kb-line, #e2e8f0);
  padding: 12px 0;
}
.meta {
  color: var(--kb-muted, #64748b);
  font-size: 12px;
  margin-bottom: 6px;
}
.content {
  white-space: pre-wrap;
  line-height: 1.6;
}
.sediment-tag {
  margin-left: 6px;
}
.warn {
  color: var(--el-color-warning);
  font-weight: 600;
}
.health-tag {
  margin-left: 6px;
  transform: scale(0.9);
}
.health-hint {
  margin-left: 4px;
  color: var(--el-text-color-secondary);
  cursor: help;
}
</style>
