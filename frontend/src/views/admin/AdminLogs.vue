<template>
  <div>
    <el-card>
      <div class="row">
        <el-input v-model="keyword" placeholder="搜索 action / target / detail" clearable style="width: 260px" @keyup.enter="load(1)" />
        <el-button type="primary" @click="load(1)">查询</el-button>
      </div>
      <el-table :data="rows" size="small" style="margin-top: 12px" v-loading="loading">
        <el-table-column prop="id" label="ID" width="80" />
        <el-table-column prop="userId" label="用户ID" width="90" />
        <el-table-column prop="action" label="操作" width="180" />
        <el-table-column prop="target" label="对象" min-width="120" show-overflow-tooltip />
        <el-table-column prop="detail" label="详情" min-width="220" show-overflow-tooltip />
        <el-table-column prop="createTime" label="时间" width="180" />
      </el-table>
      <el-pagination
        style="margin-top: 12px"
        layout="prev, pager, next, total"
        :total="total"
        :page-size="pageSize"
        :current-page="pageNum"
        @current-change="load"
      />
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { adminApi } from '@/api'

const rows = ref<any[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = 20
const keyword = ref('')
const loading = ref(false)

async function load(page?: number) {
  if (page) pageNum.value = page
  loading.value = true
  try {
    const res = await adminApi.logs({ pageNum: pageNum.value, pageSize, keyword: keyword.value || undefined })
    rows.value = res.data.list || []
    total.value = res.data.total || 0
  } finally {
    loading.value = false
  }
}

onMounted(() => load())
</script>

<style scoped>
.row {
  display: flex;
  gap: 8px;
}
</style>
