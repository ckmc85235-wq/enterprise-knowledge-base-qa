<template>
  <div class="tags-view">
    <router-link
      v-for="t in visited"
      :key="t.path"
      :to="t.path"
      class="tag"
      :class="{ active: t.path === route.path }"
    >
      {{ t.title }}
      <el-icon v-if="!t.affix" class="close" @click.prevent.stop="close(t)"><Close /></el-icon>
    </router-link>
  </div>
</template>

<script setup lang="ts">
import { ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Close } from '@element-plus/icons-vue'

interface Tab {
  path: string
  title: string
  affix?: boolean
}

const route = useRoute()
const router = useRouter()

// 首页固定不可关闭，其余路由进入即开新页签
const visited = ref<Tab[]>([{ path: '/dashboard', title: '工作台', affix: true }])

watch(
  () => route.path,
  () => {
    if (!visited.value.some((t) => t.path === route.path)) {
      visited.value.push({
        path: route.path,
        title: (route.meta.title as string) || route.path,
      })
    }
  },
  { immediate: true },
)

function close(t: Tab) {
  const i = visited.value.findIndex((x) => x.path === t.path)
  if (i < 0) return
  visited.value.splice(i, 1)
  if (t.path === route.path) {
    const next = visited.value[i - 1] || visited.value[0]
    router.push(next.path)
  }
}
</script>

<style scoped>
.tags-view {
  background: var(--kb-panel, #fff);
  border-bottom: 1px solid var(--kb-line, #e2e8f0);
  padding: 6px 16px;
  display: flex;
  gap: 6px;
  flex-wrap: wrap;
}
.tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px 10px;
  border: 1px solid var(--kb-line, #e2e8f0);
  border-radius: 4px;
  font-size: 12px;
  color: var(--kb-muted, #64748b);
  background: var(--kb-hover, #f8fafc);
  text-decoration: none;
  transition: all 0.15s;
}
.tag:hover {
  color: var(--kb-accent-ink, #3b82f6);
  border-color: var(--kb-line, #bfdbfe);
}
.tag.active {
  color: var(--kb-accent-ink, #1d4ed8);
  background: var(--kb-accent-soft, #eff6ff);
  border-color: var(--kb-line, #93c5fd);
}
.close {
  font-size: 12px;
  border-radius: 50%;
  transition: all 0.15s;
}
.close:hover {
  background: var(--kb-danger-soft, #fecaca);
  color: var(--kb-danger, #b91c1c);
}
</style>
