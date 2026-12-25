<template>
  <div class="not-found">
    <div class="code">404</div>
    <h1>页面未找到</h1>
    <p>您访问的页面不存在或已被删除。</p>
    <el-button type="primary" @click="$router.push('/dashboard')">返回首页</el-button>
  </div>
</template>

<script setup lang="ts"></script>

<style scoped>
.not-found {
  height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, var(--kb-bg, #f8fafc), var(--kb-panel, #e2e8f0));
}
.code {
  font-size: 96px;
  font-weight: 800;
  background: linear-gradient(135deg, #3b82f6, #1d4ed8);
  -webkit-background-clip: text;
  -webkit-text-fill-color: transparent;
  background-clip: text;
  margin-bottom: 8px;
}
h1 {
  color: var(--kb-ink, #0f172a);
  margin: 0 0 8px;
}
p {
  color: var(--kb-muted, #64748b);
  margin: 0 0 24px;
}
</style>
