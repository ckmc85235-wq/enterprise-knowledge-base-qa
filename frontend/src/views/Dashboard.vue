<template>
  <div class="dashboard">
    <el-row :gutter="16">
      <el-col :span="6">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-icon" style="background: var(--kb-accent-soft)"><el-icon :size="28" color="var(--kb-accent-ink)"><Collection /></el-icon></div>
          <div class="stat-info">
            <div class="stat-label">知识库</div>
            <div class="stat-value">{{ stats.kbCount }}</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-icon" style="background: var(--kb-ok-soft)"><el-icon :size="28" color="var(--kb-ok)"><Document /></el-icon></div>
          <div class="stat-info">
            <div class="stat-label">文档数</div>
            <div class="stat-value">{{ stats.docCount }}</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-icon" style="background: var(--kb-warn-soft)"><el-icon :size="28" color="var(--kb-warn)"><ChatDotRound /></el-icon></div>
          <div class="stat-info">
            <div class="stat-label">对话次数</div>
            <div class="stat-value">{{ stats.chatCount }}</div>
          </div>
        </el-card>
      </el-col>
      <el-col :span="6">
        <el-card class="stat-card" shadow="hover">
          <div class="stat-icon" style="background: var(--kb-danger-soft)"><el-icon :size="28" color="var(--kb-danger)"><UserFilled /></el-icon></div>
          <div class="stat-info">
            <div class="stat-label">当前用户</div>
            <div class="stat-value username">{{ displayUser }}</div>
          </div>
        </el-card>
      </el-col>
    </el-row>

    <el-row :gutter="16" style="margin-top: 16px">
      <el-col :span="12">
        <el-card shadow="hover">
          <template #header>
            <div class="card-header"><el-icon><InfoFilled /></el-icon>系统说明</div>
          </template>
          <div class="desc">
            <p>欢迎使用 <b>企业智能知识库问答系统</b>。本项目基于 Lucene + DeepSeek API 实现混合检索 RAG。</p>
            <el-divider />
            <p><b>使用步骤：</b></p>
            <ol class="steps">
              <li v-if="canCreate">前往「知识库」创建知识库</li>
              <li v-else>请联系管理员将你加入相应知识库的成员（公开库可直接阅读）</li>
              <li v-if="canCreate">进入知识库，上传 PDF/Word/Markdown/Text 文档</li>
              <li v-else>在被授权管理的知识库中可上传文档；只读成员仅能检索与问答</li>
              <li>系统后台异步：解析 → 分块 → 向量化 → 建索引</li>
              <li>进入「智能问答」开始对话，答案附带引用溯源</li>
            </ol>
          </div>
        </el-card>
      </el-col>
      <el-col :span="12">
        <el-card shadow="hover">
          <template #header>
            <div class="card-header"><el-icon><Cpu /></el-icon>技术栈</div>
          </template>
          <el-descriptions :column="2" size="small" border>
            <el-descriptions-item label="后端">Spring Boot 3.2.5 (JDK 17)</el-descriptions-item>
            <el-descriptions-item label="ORM">MyBatis-Plus 3.5.6</el-descriptions-item>
            <el-descriptions-item label="存储">MySQL 8 + Redis + MinIO</el-descriptions-item>
            <el-descriptions-item label="索引">Lucene 9.11 (HNSW + BM25)</el-descriptions-item>
            <el-descriptions-item label="LLM">DeepSeek Chat (SSE 流式)</el-descriptions-item>
            <el-descriptions-item label="Embedding">BAAI/bge-m3 @SiliconFlow</el-descriptions-item>
            <el-descriptions-item label="前端">Vue 3 + TS + Element Plus</el-descriptions-item>
            <el-descriptions-item label="文档">Knife4j OpenAPI 3</el-descriptions-item>
          </el-descriptions>
        </el-card>
      </el-col>
    </el-row>
  </div>
</template>

<script setup lang="ts">
import { reactive, computed, onMounted } from 'vue'
import { useUserStore } from '@/stores/user'
import { dashboardApi } from '@/api'
import {
  Collection,
  Document,
  ChatDotRound,
  UserFilled,
  InfoFilled,
  Cpu,
} from '@element-plus/icons-vue'

const userStore = useUserStore()
const displayUser = computed(() =>
  userStore.userInfo?.realName || userStore.userInfo?.username || '未登录',
)
const canCreate = computed(() =>
  userStore.hasRole('ADMIN') || (userStore.userInfo as any)?.canCreateKb === true,
)

const stats = reactive({
  kbCount: 0,
  docCount: 0,
  chatCount: 0,
})

onMounted(async () => {
  try {
    const res = await dashboardApi.summary()
    stats.kbCount = res.data.kbCount || 0
    stats.docCount = res.data.docCount || 0
    stats.chatCount = res.data.chatCount || 0
  } catch {
    // 统计失败不阻断工作台
  }
})
</script>

<style scoped>
.dashboard {
  padding: 4px;
}
.stat-card {
  display: flex;
  align-items: center;
  gap: 16px;
}
.stat-icon {
  width: 56px;
  height: 56px;
  border-radius: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}
.stat-info {
  flex: 1;
  min-width: 0;
}
.stat-label {
  font-size: 13px;
  color: var(--kb-muted, #64748b);
}
.stat-value {
  font-size: 24px;
  font-weight: 700;
  color: var(--kb-ink, #0f172a);
  margin-top: 4px;
}
.stat-value.username {
  font-size: 16px;
  color: #1d4ed8;
}
.card-header {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 600;
}
.desc p {
  color: var(--kb-ink-2, #334155);
  line-height: 1.8;
}
.steps {
  padding-left: 20px;
  color: var(--kb-ink-2, #334155);
  line-height: 2;
}
</style>
