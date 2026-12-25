<template>
  <router-view />
</template>

<script setup lang="ts">
import { onMounted } from 'vue'
import { initRefusalConfig } from '@/utils/answerGuard'

onMounted(() => {
  // 启动拉取拒答词表（需登录；未登录失败则降级本地兜底，登录后刷新页面会再拉）
  initRefusalConfig()
})
</script>
