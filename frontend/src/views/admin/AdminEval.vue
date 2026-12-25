<template>
  <div>
    <div class="toolbar">
      <span class="title">评估可视化</span>
      <div style="display: flex; gap: 8px">
        <el-select v-model="kbId" placeholder="选择知识库" style="width: 220px">
          <el-option v-for="kb in kbs" :key="kb.id" :label="kb.name" :value="kb.id" />
        </el-select>
        <el-button type="primary" :loading="running" @click="run">运行实验</el-button>
      </div>
    </div>
    <el-alert v-if="summary" :title="summary" type="info" :closable="false" style="margin-bottom: 12px" />
    <el-alert
      v-if="conclusions.length"
      type="success"
      :closable="false"
      style="margin-bottom: 12px"
    >
      <div v-for="(c, i) in conclusions" :key="i">{{ c }}</div>
    </el-alert>
    <el-empty v-if="!rows.length && !running" description="选择知识库后运行实验" />
    <el-row v-if="rows.length" :gutter="12">
      <el-col :span="12">
        <el-card header="命中率对比（%）">
          <div ref="hitChart" class="chart"></div>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card header="检索延迟对比（ms）">
          <div ref="latencyChart" class="chart"></div>
        </el-card>
      </el-col>
    </el-row>
    <el-card v-if="rows.length" header="实验明细" style="margin-top: 12px">
      <el-table :data="rows" size="small">
        <el-table-column prop="group" label="组别" width="110" />
        <el-table-column prop="name" label="方案" width="160" />
        <el-table-column prop="hitRate" label="命中率%" width="100" />
        <el-table-column prop="latencyMs" label="耗时ms" width="100" />
        <el-table-column prop="remark" label="备注" />
      </el-table>
    </el-card>
    <el-card header="实验历史（txt 日志，可下载；勾选 2 条可对比）" style="margin-top: 12px">
      <div style="margin-bottom: 8px; display: flex; gap: 8px">
        <el-button type="primary" :disabled="selected.length !== 2" @click="openCompare">对比所选 2 条</el-button>
        <el-button type="danger" :disabled="!selected.length" @click="removeSelected">删除选中</el-button>
      </div>
      <el-empty v-if="!history.length" description="还没有历史记录，运行实验后自动保存" :image-size="60" />
      <el-table
        v-else
        ref="historyTable"
        :data="history"
        size="small"
        @selection-change="(v: any[]) => (selected = v)"
      >
        <el-table-column type="selection" width="44" :selectable="(row: any) => selected.length < 2 || isSelectedRow(row)" />
        <el-table-column prop="name" label="文件名" min-width="280" />
        <el-table-column prop="modified" label="运行时间" width="180" />
        <el-table-column prop="size" label="大小(B)" width="100" />
        <el-table-column label="操作" width="100">
          <template #default="{ row }">
            <el-button link type="primary" @click="download(row.name)">下载</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>
    <el-dialog v-model="compareVisible" title="实验对比" width="900px" @closed="disposeCompareCharts">
      <el-alert v-if="compareError" :title="compareError" type="error" :closable="false" />
      <el-row v-if="compareRows.length" :gutter="20">
        <el-col :span="12">
          <div class="compare-chart-title">实验组 A：{{ compareNameA }}（平均命中率 {{ avgHitA }}%）</div>
          <div ref="cmpHitChart" class="chart" style="height: 260px"></div>
          <el-table :data="rowsA" size="small" border style="margin-top: 8px" max-height="260">
            <el-table-column prop="key" label="方案" min-width="150" />
            <el-table-column prop="hitRate" label="命中率%" width="90" />
            <el-table-column prop="latencyMs" label="耗时ms" width="90" />
          </el-table>
        </el-col>
        <el-col :span="12">
          <div class="compare-chart-title">实验组 B：{{ compareNameB }}（平均命中率 {{ avgHitB }}%）</div>
          <div ref="cmpLatChart" class="chart" style="height: 260px"></div>
          <el-table :data="rowsB" size="small" border style="margin-top: 8px" max-height="260">
            <el-table-column prop="key" label="方案" min-width="150" />
            <el-table-column prop="hitRate" label="命中率%" width="90" />
            <el-table-column prop="latencyMs" label="耗时ms" width="90" />
          </el-table>
        </el-col>
      </el-row>
      <el-divider v-if="compareNotes.length" style="margin: 14px 0" />
      <div v-if="compareNotes.length" style="color: var(--kb-muted); font-size: 13px">
        <div style="font-weight: 600; margin-bottom: 4px">结论</div>
        <div v-for="(c, i) in compareNotes" :key="i">{{ c }}</div>
      </div>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import * as echarts from 'echarts'
import { adminApi, kbApi } from '@/api'

const kbs = ref<any[]>([])
const kbId = ref<number>()
const running = ref(false)
const rows = ref<any[]>([])
const summary = ref('')
const hitChart = ref<HTMLElement | null>(null)
const latencyChart = ref<HTMLElement | null>(null)
let hitInstance: echarts.ECharts | null = null
let latencyInstance: echarts.ECharts | null = null

async function run() {
  if (!kbId.value) return
  running.value = true
  rows.value = []
  summary.value = ''
  try {
    const res = await adminApi.experiment(kbId.value)
    rows.value = res.data.rows || []
    conclusions.value = res.data.conclusions || []
    summary.value = `样本 ${res.data.sampleSize ?? 0} 组 · 向量检索${res.data.embeddingReady ? '已启用' : '未启用（仅 BM25）'} · ${res.data.note || ''}`
    await nextTick()
    render()
    await loadHistory()
  } finally {
    running.value = false
  }
}

function render() {
  if (!hitChart.value || !latencyChart.value || !rows.value.length) return
  hitInstance?.dispose()
  latencyInstance?.dispose()
  const labels = rows.value.map((r) => `${r.group}·${r.name}`)
  hitInstance = echarts.init(hitChart.value)
  hitInstance.setOption({
    textStyle: { color: '#a7afb8' },
    tooltip: { trigger: 'axis' },
    grid: { left: 50, right: 20, bottom: 80, top: 20 },
    xAxis: { type: 'category', data: labels, axisLabel: { rotate: 30, fontSize: 11 } },
    yAxis: { type: 'value', max: 100 },
    series: [{ type: 'bar', data: rows.value.map((r) => r.hitRate), itemStyle: { color: '#8ca4c4' } }],
  })
  latencyInstance = echarts.init(latencyChart.value)
  latencyInstance.setOption({
    textStyle: { color: '#a7afb8' },
    tooltip: { trigger: 'axis' },
    grid: { left: 60, right: 20, bottom: 80, top: 20 },
    xAxis: { type: 'category', data: labels, axisLabel: { rotate: 30, fontSize: 11 } },
    yAxis: { type: 'value' },
    series: [{ type: 'bar', data: rows.value.map((r) => r.latencyMs), itemStyle: { color: '#82b99a' } }],
  })
}

function onResize() {
  hitInstance?.resize()
  latencyInstance?.resize()
  cmpHitInstance?.resize()
  cmpLatInstance?.resize()
}

const history = ref<any[]>([])
const selected = ref<any[]>([])
const conclusions = ref<string[]>([])
const compareVisible = ref(false)
const compareRows = ref<any[]>([])
const rowsA = ref<any[]>([])
const rowsB = ref<any[]>([])
const compareNotes = ref<string[]>([])
const compareNameA = ref('')
const compareNameB = ref('')
const cmpHitChart = ref<HTMLElement | null>(null)
const cmpLatChart = ref<HTMLElement | null>(null)
const avgHitA = ref('-')
const avgHitB = ref('-')
let cmpHitInstance: echarts.ECharts | null = null
let cmpLatInstance: echarts.ECharts | null = null
let compareError = ''
const historyTable = ref<any>(null)

function renderCompareCharts() {
  if (!cmpHitChart.value || !cmpLatChart.value) return
  cmpHitInstance?.dispose()
  cmpLatInstance?.dispose()
  const labels = compareRows.value.map((r) => r.key)
  const ma = new Map(rowsA.value.map((r) => [r.key, Number(r.hitRate)]))
  const mb = new Map(rowsB.value.map((r) => [r.key, Number(r.hitRate)]))
  const hitA = labels.map((k) => (ma.has(k) ? ma.get(k)! : null))
  const hitB = labels.map((k) => (mb.has(k) ? mb.get(k)! : null))
  const maxY = 100
  const base = {
    tooltip: { trigger: 'axis' },
    grid: { left: 45, right: 15, bottom: 90, top: 20 },
    xAxis: { type: 'category', data: labels, axisLabel: { rotate: 40, fontSize: 10 } },
    yAxis: { type: 'value', max: 105 },
  }
  cmpHitInstance = echarts.init(cmpHitChart.value)
  cmpHitInstance.setOption({
    textStyle: { color: '#a7afb8' },
    ...base,
    series: [{ type: 'bar', data: hitA, itemStyle: { color: '#8ca4c4' }, label: { show: true, position: 'top', fontSize: 10 } }],
  })
  cmpLatInstance = echarts.init(cmpLatChart.value)
  cmpLatInstance.setOption({
    textStyle: { color: '#a7afb8' },
    ...base,
    series: [{ type: 'bar', data: hitB, itemStyle: { color: '#f59e0b' }, label: { show: true, position: 'top', fontSize: 10 } }],
  })
}

function disposeCompareCharts() {
  cmpHitInstance?.dispose()
  cmpLatInstance?.dispose()
  cmpHitInstance = null
  cmpLatInstance = null
}

async function loadHistory() {
  const res = await adminApi.experimentHistory()
  history.value = res.data || []
}

async function parseRows(name: string) {
  const res = await adminApi.experimentContent(name)
  const lines = (res.data || '').split('\n')
  const rows: any[] = []
  const notes: string[] = []
  let inTable = false
  for (const line of lines) {
    if (line.startsWith('组别\t')) {
      inTable = true
      continue
    }
    if (inTable && line.includes('\t')) {
      const [group, name, hitRate, latencyMs, ...rest] = line.split('\t')
      rows.push({ key: `${group}·${name}`, group, name, hitRate, latencyMs, remark: rest.join('\t') })
    } else if (line.startsWith('结论：')) {
      notes.push(line.replace('结论：', ''))
    }
  }
  return { rows, notes }
}

function openCompare() {
  compareError = ''
  const [a, b] = selected.value
  Promise.all([parseRows(a.name), parseRows(b.name)])
    .then(([ra, rb]) => {
      compareNameA.value = a.name
      compareNameB.value = b.name
      avgHitA.value = ra.rows.length
        ? Math.round((ra.rows.reduce((acc, r) => acc + (Number(r.hitRate) || 0), 0) / ra.rows.length) * 10) / 10 + ''
        : '-'
      avgHitB.value = rb.rows.length
        ? Math.round((rb.rows.reduce((acc, r) => acc + (Number(r.hitRate) || 0), 0) / rb.rows.length) * 10) / 10 + ''
        : '-'
      const keys = Array.from(new Set([...ra.rows.map((r) => r.key), ...rb.rows.map((r) => r.key)]))
      const ma = new Map(ra.rows.map((r) => [r.key, r]))
      const mb = new Map(rb.rows.map((r) => [r.key, r]))
      compareRows.value = keys.map((k) => ({ key: k }))
      rowsA.value = ra.rows.map((r) => ({ ...r, key: r.key }))
      rowsB.value = rb.rows.map((r) => ({ ...r, key: r.key }))
      compareNotes.value = [
        ...ra.notes.map((n) => `[A ${a.name}] ${n}`),
        ...rb.notes.map((n) => `[B ${b.name}] ${n}`),
      ]
      compareVisible.value = true
      nextTick(() => renderCompareCharts())
    })
    .catch((e) => {
      compareError = e?.message || '读取失败'
      compareVisible.value = true
    })
}

function isSelectedRow(row: any) {
  return selected.value.some((s) => s.name === row.name)
}

async function removeSelected() {
  try {
    await ElMessageBox.confirm(`删除选中的 ${selected.value.length} 条实验记录？`, '确认', { type: 'warning' })
  } catch {
    return
  }
  for (const item of selected.value) {
    await adminApi.experimentDelete(item.name)
  }
  selected.value = []
  await loadHistory()
}

async function download(name: string) {
  const blob: Blob = await adminApi.experimentDownload(name)
  const url = URL.createObjectURL(blob)
  const a = document.createElement('a')
  a.href = url
  a.download = name
  a.click()
  URL.revokeObjectURL(url)
}

onMounted(async () => {
  const res = await kbApi.list({ pageNum: 1, pageSize: 100 })
  kbs.value = res.data.list || []
  if (kbs.value.length) kbId.value = kbs.value[0].id
  window.addEventListener('resize', onResize)
  await loadHistory()
})

onUnmounted(() => {
  window.removeEventListener('resize', onResize)
  hitInstance?.dispose()
  latencyInstance?.dispose()
})
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.title {
  font-weight: 600;
}
.chart {
  height: 360px;
  width: 100%;
}
.compare-chart-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--kb-ink-2, #334155);
  margin-bottom: 6px;
}
</style>
