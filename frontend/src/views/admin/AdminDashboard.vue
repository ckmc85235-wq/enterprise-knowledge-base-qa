<template>
  <div>
    <el-alert
      v-if="health && health.degraded"
      type="error"
      :closable="false"
      show-icon
      :title="`依赖异常：${degradedNames}（相关功能可能失败，请检查基础设施）`"
      style="margin-bottom: 12px"
    />
    <el-row :gutter="16">
      <el-col :span="6">
        <el-card shadow="hover"><div class="label">用户</div><div class="value">{{ stats.userCount ?? 0 }}</div></el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover"><div class="label">知识库</div><div class="value">{{ stats.kbCount ?? 0 }}</div></el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover"><div class="label">文档 / 分块</div><div class="value">{{ stats.docCount ?? 0 }} / {{ stats.chunkCount ?? 0 }}</div></el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover"><div class="label">点踩</div><div class="value">{{ stats.dislikeCount ?? 0 }}</div></el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :span="8">
        <el-card shadow="hover">
          <div class="label">MySQL <span class="dot" :class="health?.mysql ? 'dot-ok' : health === null ? 'dot-unknown' : 'dot-bad'" /></div>
          <div class="value">{{ health === null ? '—' : health.mysql ? '正常' : '不可用' }}</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="hover">
          <div class="label">Redis <span class="dot" :class="health?.redis ? 'dot-ok' : health === null ? 'dot-unknown' : 'dot-bad'" /></div>
          <div class="value">{{ health === null ? '—' : health.redis ? '正常' : '不可用' }}</div>
        </el-card>
      </el-col>
      <el-col :span="8">
        <el-card shadow="hover">
          <div class="label">MinIO <span class="dot" :class="health?.minio ? 'dot-ok' : health === null ? 'dot-unknown' : 'dot-bad'" /></div>
          <div class="value">{{ health === null ? '—' : health.minio ? '正常' : '不可用' }}</div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="label">缓存命中率</div>
          <div class="value">{{ stats.cacheHitRate ?? 0 }}%</div>
          <div class="sub">命中 {{ stats.cacheHit ?? 0 }} / 未命中 {{ stats.cacheMiss ?? 0 }} · 累计数据（自系统启动以来）</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="label">引用准确率</div>
          <div class="value">{{ citation.accuracy == null ? '—' : citation.accuracy + '%' }}</div>
          <div class="sub">弱引用 {{ citation.weakReferences ?? 0 }} 次（相似度 &lt; 0.5）</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="label">引用幻觉</div>
          <div class="value">{{ citation.hallucinatedCitations ?? 0 }} 次</div>
          <div class="sub">累计 / 总引用 {{ citation.totalCitations ?? 0 }} 条</div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card shadow="hover">
          <div class="label">重复追问</div>
          <div class="value">{{ stats.repeatAskCount ?? 0 }} 次</div>
          <div class="sub">同会话逐字重问（回答未满足预期信号）</div>
        </el-card>
      </el-col>
    </el-row>

    <el-card shadow="hover" style="margin-top: 16px">
      <div class="trend-head">
        <span class="label" style="margin: 0">质量趋势</span>
        <div style="display: flex; gap: 8px; align-items: center">
          <el-button size="small" @click="exportConversations">导出对话记录</el-button>
          <el-button size="small" @click="exportAuditLogs">导出审计日志</el-button>
          <el-radio-group v-model="trendDays" size="small" @change="loadTrend">
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
          </el-radio-group>
        </div>
      </div>
      <div ref="trendChartEl" class="trend-chart" v-loading="trendLoading" />
      <div class="sub">左轴：每日问答 / 赞 / 踩 / 追问；右轴：弱引用 / 幻觉 / 疑似追问</div>
    </el-card>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :span="10">
        <el-card header="模型与检索参数">
          <el-form :model="config" label-width="120px">
            <el-form-item label="对话模型"><el-input v-model="config.chatModel" /></el-form-item>
            <el-form-item label="Embedding"><el-input v-model="config.embeddingModel" /></el-form-item>
            <el-form-item label="Rerank"><el-input v-model="config.rerankModel" /></el-form-item>
            <el-form-item label="对话密钥"><el-input v-model="config.chatApiKey" type="password" show-password :placeholder="keyMask.chat || '未配置'" /></el-form-item>
            <el-form-item label="Embedding密钥"><el-input v-model="config.embeddingApiKey" type="password" show-password :placeholder="keyMask.embedding || '未配置'" /></el-form-item>
            <el-form-item label="Rerank密钥"><el-input v-model="config.rerankApiKey" type="password" show-password :placeholder="keyMask.rerank || '未配置'" /></el-form-item>
            <el-form-item label="分块大小"><el-input-number v-model="config.chunkSize" :min="80" :max="2000" /></el-form-item>
            <el-form-item label="重叠"><el-input-number v-model="config.chunkOverlap" :min="0" :max="400" /></el-form-item>
            <el-form-item label="启用重排"><el-switch v-model="rerankOn" /></el-form-item>
            <el-form-item label="查询改写"><el-switch v-model="rewriteOn" /></el-form-item>
            <el-button type="primary" @click="saveConfig">保存</el-button>
            <el-button @click="reindex">重建索引</el-button>
          </el-form>
        </el-card>
      </el-col>
      <el-col :span="14">
        <el-card header="对比实验">
          <div class="row">
            <el-select v-model="expKbId" placeholder="选择知识库" style="width: 220px">
              <el-option v-for="kb in kbs" :key="kb.id" :label="kb.name" :value="kb.id" />
            </el-select>
            <el-button type="primary" :loading="expLoading" @click="runExp">运行 5 组实验</el-button>
          </div>
          <el-table :data="rows" size="small" style="margin-top: 12px" max-height="360">
            <el-table-column prop="group" label="组别" width="110" />
            <el-table-column prop="name" label="方案" width="140" />
            <el-table-column prop="hitRate" label="命中率%" width="90" />
            <el-table-column prop="latencyMs" label="耗时ms" width="90" />
            <el-table-column prop="remark" label="备注" />
          </el-table>
          <p class="note">{{ note }}</p>
          <el-divider style="margin: 12px 0" />
          <div class="row" style="justify-content: space-between">
            <span class="label">实验历史（txt 可下载）</span>
            <el-button link type="primary" @click="loadExpHistory">刷新</el-button>
          </div>
          <el-table :data="expHistory" size="small" max-height="220">
            <el-table-column prop="name" label="文件名" min-width="240" show-overflow-tooltip />
            <el-table-column prop="modified" label="运行时间" width="160" />
            <el-table-column label="操作" width="120">
              <template #default="{ row }">
                <el-button link type="primary" @click="downloadExp(row.name)">下载</el-button>
                <el-button link type="danger" @click="removeExp(row.name)">删除</el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-card>
      </el-col>
    </el-row>

    <el-card header="待优化反馈（点踩）" style="margin-top: 16px">
      <div class="row" style="margin-bottom: 12px; justify-content: space-between">
        <div style="display: flex; gap: 8px; align-items: center">
          <el-radio-group v-model="feedbackType" @change="load">
            <el-radio-button value="DISLIKE">点踩（待改进）</el-radio-button>
            <el-radio-button value="LIKE">点赞（优质沉淀）</el-radio-button>
          </el-radio-group>
          <span class="label">按原因筛选：</span>
          <el-select v-model="reasonFilter" clearable placeholder="全部原因" style="width: 180px" @change="load">
            <el-option v-for="(label, key) in REASON_LABELS" :key="key" :label="label" :value="key" />
          </el-select>
        </div>
        <div style="display: flex; gap: 8px; align-items: center">
          <span class="label">写入目标：</span>
          <el-select v-model="batchKbId" placeholder="选择知识库" style="width: 180px">
            <el-option v-for="kb in kbs" :key="kb.id" :label="kb.name" :value="kb.id" />
          </el-select>
          <span class="label">已选 {{ selectedFeedback.length }} 条</span>
          <el-button type="primary" :disabled="!selectedFeedback.length || !batchKbId" :loading="batchLoading" @click="batchToKb">
            批量写入知识库
          </el-button>
        </div>
      </div>
      <div v-if="reasons.length" class="reason-bar">
        <span class="reason-title">点踩原因分布：</span>
        <el-tag v-for="r in reasons" :key="r.reason" size="small" type="warning" style="margin-right: 6px">
          {{ reasonLabel(r.reason) }} × {{ r.count }}
        </el-tag>
      </div>
      <el-table :data="feedbacks" size="small" @selection-change="(v: any[]) => (selectedFeedback = v)">
        <el-table-column type="selection" width="44" />
        <el-table-column prop="question" label="问题" min-width="180" show-overflow-tooltip />
        <el-table-column prop="answer" label="回答" min-width="240" show-overflow-tooltip />
        <el-table-column prop="feedback" label="反馈" width="100" />
        <el-table-column label="原因" width="140">
          <template #default="{ row }">
            <el-tag v-if="row.reason" size="small" type="warning">{{ reasonLabel(row.reason) }}</el-tag>
            <span v-else style="color: var(--kb-faint)">未填写</span>
          </template>
        </el-table-column>
        <el-table-column prop="note" label="补充说明" min-width="160" show-overflow-tooltip />
        <el-table-column prop="createTime" label="时间" width="180" />
        <el-table-column label="写入知识库" width="260">
          <template #default="{ row }">
            <div style="display: flex; gap: 8px; align-items: center">
              <el-select v-model="row.targetKbId" placeholder="选择知识库" size="small" style="width: 150px">
                <el-option v-for="kb in kbs" :key="kb.id" :label="kb.name" :value="kb.id" />
              </el-select>
              <el-button size="small" type="primary" :loading="row.saving" @click="toKb(row)">写入</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import * as echarts from 'echarts'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi, kbApi } from '@/api'

const stats = ref<any>({})
const citation = ref<any>({})
const config = reactive<any>({})
const keyMask = reactive({ chat: '', embedding: '', rerank: '' })
const rerankOn = ref(true)
const rewriteOn = ref(true)
const feedbacks = ref<any[]>([])
const kbs = ref<any[]>([])
const expKbId = ref<number>()
const expHistory = ref<any[]>([])
const expLoading = ref(false)
const rows = ref<any[]>([])
const note = ref('')
const reasons = ref<any[]>([])
const reasonFilter = ref<string>()
const feedbackType = ref<'DISLIKE' | 'LIKE'>('DISLIKE')
const selectedFeedback = ref<any[]>([])
const batchKbId = ref<number>()
const batchLoading = ref(false)

const REASON_LABELS: Record<string, string> = {
  WRONG_ANSWER: '答非所问',
  WRONG_CONTENT: '内容错误',
  OUTDATED: '信息过时',
  BAD_CITATION: '引用不相关',
  NOT_FOUND: '没找到相关信息',
  OTHER: '其他',
}

function reasonLabel(r?: string) {
  if (!r) return '未填写'
  return REASON_LABELS[r] || r
}

async function load() {
  const [s, c, f, k, cs] = await Promise.all([
    adminApi.stats(),
    adminApi.config(),
    adminApi.feedback(feedbackType.value, reasonFilter.value || undefined),
    kbApi.list({ pageNum: 1, pageSize: 100 }),
    adminApi.citationStats(),
  ])
  adminApi.feedbackReasons().then((r) => { reasons.value = r.data || [] }).catch(() => {})
  stats.value = s.data || {}
  citation.value = cs.data || {}
  Object.assign(config, c.data || {})
  keyMask.chat = config.chatApiKey || ''
  keyMask.embedding = config.embeddingApiKey || ''
  keyMask.rerank = config.rerankApiKey || ''
  config.chatApiKey = ''
  config.embeddingApiKey = ''
  config.rerankApiKey = ''
  rerankOn.value = config.enableRerank !== 0
  rewriteOn.value = config.enableRewrite !== 0
  feedbacks.value = f.data || []
  kbs.value = k.data.list || []
  if (!expKbId.value && kbs.value.length) expKbId.value = kbs.value[0].id
  if (!batchKbId.value && kbs.value.length) batchKbId.value = kbs.value[0].id
  await loadExpHistory()
}

async function saveConfig() {
  config.enableRerank = rerankOn.value ? 1 : 0
  config.enableRewrite = rewriteOn.value ? 1 : 0
  await adminApi.updateConfig(config)
  ElMessage.success('已保存，新上传的文档按新分块参数解析')
  await load()
}

async function reindex() {
  const res = await adminApi.reindex()
  ElMessage.success(`已重建 ${res.data.chunks} 个分块`)
  load()
}

async function batchToKb() {
  const ids = selectedFeedback.value.map((r) => r.messageId)
  if (!ids.length || !batchKbId.value) return
  batchLoading.value = true
  try {
    const res = await adminApi.feedbackBatchToKb(ids, batchKbId.value)
    ElMessage.success(`批量写入完成：成功 ${res.data.success} 条，跳过 ${res.data.skipped} 条`)
    if (res.data.errors?.length) console.warn('批量写入错误：', res.data.errors)
    selectedFeedback.value = []
    await load()
  } finally {
    batchLoading.value = false
  }
}

async function loadExpHistory() {
  const res = await adminApi.experimentHistory()
  expHistory.value = res.data || []
}

async function removeExp(name: string) {
  try {
    await ElMessageBox.confirm(`删除实验记录「${name}」？`, '确认', { type: 'warning' })
  } catch {
    return
  }
  await adminApi.experimentDelete(name)
  ElMessage.success('已删除')
  await loadExpHistory()
}

async function downloadExp(name: string) {
  const blob: Blob = await adminApi.experimentDownload(name)
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  a.click()
  URL.revokeObjectURL(url)
}

async function runExp() {
  if (!expKbId.value) return
  expLoading.value = true
  try {
    const res = await adminApi.experiment(expKbId.value)
    rows.value = res.data.rows || []
    note.value = res.data.note || ''
    await loadExpHistory()
  } finally {
    expLoading.value = false
  }
}

async function toKb(row: any) {
  if (!row.targetKbId) {
    ElMessage.warning('请先选择知识库')
    return
  }
  row.saving = true
  try {
    const res = await adminApi.feedbackToKb(row.messageId, row.targetKbId)
    ElMessage.success(`已入库并开始解析，文档 #${res.data.documentId}`)
  } finally {
    row.saving = false
  }
}

const health = ref<{ mysql: boolean; redis: boolean; minio: boolean; degraded?: boolean } | null>(null)
const degradedNames = computed(() => {
  if (!health.value) return ''
  const bad: string[] = []
  if (!health.value.mysql) bad.push('MySQL')
  if (!health.value.redis) bad.push('Redis')
  if (!health.value.minio) bad.push('MinIO')
  return bad.join(' / ')
})

async function loadHealth() {
  // 后端健康接口恒为 HTTP 200（降级由 degraded 字段表达），200 之外才视为网络级失败
  try {
    const r = await adminApi.health()
    health.value = r.data
  } catch {
    health.value = null
  }
}

/* ═══ 质量趋势图（echarts 双 Y 轴） ═══ */
const trendChartEl = ref<HTMLDivElement>()
const trendDays = ref(7)
const trendLoading = ref(false)
const trend = ref<any>(null)
let trendChart: echarts.ECharts | null = null

async function loadTrend() {
  trendLoading.value = true
  try {
    const r = await adminApi.qualityTrend(trendDays.value)
    trend.value = r.data
    renderTrend()
  } finally {
    trendLoading.value = false
  }
}

function renderTrend() {
  if (!trendChartEl.value) return
  if (!trendChart) {
    trendChart = echarts.init(trendChartEl.value)
  }
  const d = trend.value
  if (!d) return
  const s = d.series || {}
  trendChart.setOption({
    textStyle: { color: '#a7afb8' },
    tooltip: { trigger: 'axis' },
    legend: { data: ['问答', '赞', '踩', '追问', '疑似追问', '弱引用', '幻觉'], top: 0 },
    grid: { left: 48, right: 48, top: 36, bottom: 28 },
    xAxis: { type: 'category', data: d.labels || [] },
    yAxis: [
      { type: 'value', name: '数量', minInterval: 1 },
      { type: 'value', name: '引用问题数', minInterval: 1, splitLine: { show: false } },
    ],
    series: [
      { name: '问答', type: 'line', smooth: true, data: s.answers || [], yAxisIndex: 0 },
      { name: '赞', type: 'line', smooth: true, data: s.likes || [], yAxisIndex: 0 },
      { name: '踩', type: 'line', smooth: true, data: s.dislikes || [], yAxisIndex: 0 },
      { name: '追问', type: 'line', smooth: true, data: s.repeatAsk || [], yAxisIndex: 0 },
      { name: '疑似追问', type: 'line', smooth: true, lineStyle: { type: 'dashed' }, data: s.repeatLikely || [], yAxisIndex: 0 },
      { name: '弱引用', type: 'line', smooth: true, data: s.weak || [], yAxisIndex: 1 },
      { name: '幻觉', type: 'line', smooth: true, data: s.hallucination || [], yAxisIndex: 1 },
    ],
  })
}

watch(trendDays, loadTrend)

function authHeaders() {
  const token = localStorage.getItem('token')
  return token ? ({ Authorization: `Bearer ${token}` } as Record<string, string>) : {}
}

async function downloadFile(url: string, fallbackName: string) {
  try {
    const res = await fetch(url, { headers: authHeaders() })
    if (!res.ok) {
      ElMessage.error('导出失败（' + res.status + '）')
      return
    }
    const blob = await res.blob()
    const a = document.createElement('a')
    a.href = URL.createObjectURL(blob)
    a.download = fallbackName
    a.click()
    URL.revokeObjectURL(a.href)
  } catch {
    ElMessage.error('导出失败')
  }
}

async function exportConversations() {
  const { value } = await ElMessageBox.prompt(
    '可选时间范围（格式 yyyy-MM-dd HH:mm:ss，留空导出全部）：',
    '导出对话记录 CSV',
    { inputValue: '', confirmButtonText: '导出', inputPlaceholder: 'yyyy-MM-dd 00:00:00' }
  ).catch(() => ({ value: null }))
  const qs = new URLSearchParams()
  if (value && value.trim()) qs.set('from', value.trim())
  await downloadFile('/api/admin/export/conversations?' + qs.toString(), `conversations-${new Date().toISOString().slice(0, 10)}.csv`)
}

async function exportAuditLogs() {
  await downloadFile('/api/admin/export/audit-logs', `audit-logs-${new Date().toISOString().slice(0, 10)}.csv`)
}

function handleResize() {
  trendChart?.resize()
}

onMounted(() => {
  load()
  loadHealth()
  loadTrend()
  healthTimer = window.setInterval(loadHealth, 30000)
  window.addEventListener('resize', handleResize)
  // 容器在 DOM 稳定后初始化
  nextTick(renderTrend)
})

let healthTimer: number | undefined
onBeforeUnmount(() => {
  if (healthTimer) window.clearInterval(healthTimer)
  window.removeEventListener('resize', handleResize)
  trendChart?.dispose()
  trendChart = null
})
</script>

<style scoped>
.trend-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.trend-chart {
  height: 320px;
  width: 100%;
}
.dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  display: inline-block;
  margin-left: 6px;
  vertical-align: middle;
}
.dot-ok {
  background: var(--kb-ok);
  box-shadow: 0 0 6px rgba(34, 197, 94, 0.6);
}
.dot-bad {
  background: var(--kb-danger);
  box-shadow: 0 0 6px rgba(239, 68, 68, 0.6);
}
.dot-unknown {
  background: var(--kb-faint);
}
.dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  display: inline-block;
  margin-left: 6px;
  vertical-align: middle;
}
.dot-ok {
  background: var(--kb-ok);
  box-shadow: 0 0 6px rgba(34, 197, 94, 0.6);
}
.dot-bad {
  background: var(--kb-danger);
  box-shadow: 0 0 6px rgba(239, 68, 68, 0.6);
}
.dot-unknown {
  background: var(--kb-faint);
}
.label {
  color: var(--kb-muted, #64748b);
  font-size: 13px;
}
.sub {
  color: var(--kb-faint, #94a3b8);
  font-size: 12px;
  margin-top: 4px;
}
.value {
  font-size: 22px;
  font-weight: 700;
  margin-top: 6px;
}
.reason-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
  margin-bottom: 10px;
  font-size: 13px;
}
.reason-title {
  color: var(--kb-muted, #64748b);
}
.row {
  display: flex;
  gap: 8px;
}
.note {
  color: var(--kb-muted, #64748b);
  font-size: 12px;
}
</style>
