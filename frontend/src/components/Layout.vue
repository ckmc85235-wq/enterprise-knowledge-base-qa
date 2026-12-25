<template>
  <div class="app" :data-rail="mini ? 'mini' : 'open'">
    <aside class="rail">
      <div class="rail-head">
        <span class="brand-mark">
          <BookGlyph :size="18" />
        </span>
        <span v-if="!mini" class="brand-name">智能知识库</span>
        <button v-if="!mini" class="icon-btn rail-toggle" title="收起侧栏" @click="toggleMini">
          <el-icon><Fold /></el-icon>
        </button>
      </div>

      <nav class="nav">
        <button
          v-for="item in navItems"
          :key="item.path"
          class="nav-item"
          :class="{ active: isActive(item.path) }"
          :title="item.label"
          @click="go(item.path)"
        >
          <el-icon><component :is="item.icon" /></el-icon>
          <span v-if="!mini">{{ item.label }}</span>
        </button>
      </nav>

      <template v-if="isAdmin">
        <div v-if="!mini" class="rail-sec">管理</div>
        <nav class="nav">
          <button
            v-for="item in adminItems"
            :key="item.path"
            class="nav-item"
            :class="{ active: isActive(item.path) }"
            :title="item.label"
            @click="go(item.path)"
          >
            <el-icon><component :is="item.icon" /></el-icon>
            <span v-if="!mini">{{ item.label }}</span>
          </button>
        </nav>
      </template>

      <div class="rail-sep" />
      <div v-if="!mini" class="rail-sec">快捷视图</div>
      <div class="views">
        <button
          v-for="v in quickViews"
          :key="v.key"
          class="view-item"
          :class="{ active: route.path === '/kb' && (route.query.view || 'all') === v.key }"
          :title="v.label"
          @click="goView(v.key)"
        >
          <el-icon><component :is="v.icon" /></el-icon>
          <span v-if="!mini">{{ v.label }}</span>
          <span v-if="!mini" class="vn">{{ kbCounts[v.key] || 0 }}</span>
        </button>
      </div>

      <div class="rail-foot">
        <el-dropdown trigger="click" @command="handleCommand">
          <button class="me">
            <span class="avatar">{{ avatarText }}</span>
            <span v-if="!mini" class="me-text">
              <span class="me-name">{{ displayName }}</span>
              <span class="me-role">{{ userStore.userInfo?.role || '成员' }}</span>
            </span>
          </button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="logout">退出登录</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </aside>

    <div class="shell">
      <header class="topbar">
        <button v-if="mini" class="icon-btn" title="展开侧栏" @click="toggleMini">
          <el-icon><Expand /></el-icon>
        </button>
        <el-breadcrumb separator="/">
          <el-breadcrumb-item :to="{ path: '/dashboard' }">首页</el-breadcrumb-item>
          <el-breadcrumb-item v-if="route.meta.group">{{ route.meta.group }}</el-breadcrumb-item>
          <el-breadcrumb-item v-if="route.meta.title">{{ route.meta.title }}</el-breadcrumb-item>
        </el-breadcrumb>
        <span class="spacer" />
        <el-badge :value="pendingCount" :hidden="pendingCount === 0" :max="99">
          <button class="icon-btn" title="待审批申请" @click="showNotify = true">
            <el-icon><Bell /></el-icon>
          </button>
        </el-badge>
        <button class="icon-btn" :title="theme === 'dark' ? '切换浅色' : '切换深色'" @click="toggleTheme">
          <el-icon><component :is="theme === 'dark' ? Sunny : Moon" /></el-icon>
        </button>
      </header>

      <TagsView />

      <el-main class="main-content" :class="{ flush: flushMain }">
        <router-view v-slot="{ Component }">
          <transition name="fade" mode="out-in">
            <component :is="Component" />
          </transition>
        </router-view>
      </el-main>
    </div>

    <el-drawer v-model="showNotify" title="待审批加入申请" size="420px">
      <el-empty v-if="!pending.length" description="暂无待审批申请" />
      <div v-for="p in pending" :key="p.requestId" class="notify-item">
        <div class="notify-head">
          <strong>{{ p.realName || p.username }}</strong>
          <span class="notify-sub">申请加入</span>
          <el-tag size="small" type="info">{{ p.kbName }}</el-tag>
        </div>
        <div class="notify-reason">{{ p.reason || '（未填写申请理由）' }}</div>
        <div class="notify-ops">
          <el-button size="small" type="primary" @click="doApprove(p)">同意</el-button>
          <el-button size="small" @click="doReject(p)">拒绝</el-button>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useUserStore } from '@/stores/user'
import { authApi, kbApi } from '@/api'
import { ElMessage, ElMessageBox } from 'element-plus'
import TagsView from '@/components/TagsView.vue'
import BookGlyph from '@/components/BookGlyph.vue'
import {
  Bell,
  Monitor,
  Collection,
  ChatDotRound,
  Clock,
  DataAnalysis,
  Setting,
  Fold,
  Expand,
  Sunny,
  Moon,
  User,
  Star,
  Timer,
  TrendCharts,
} from '@element-plus/icons-vue'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const isAdmin = computed(() => userStore.userInfo?.role === 'ADMIN')
const displayName = computed(() => userStore.userInfo?.realName || userStore.userInfo?.username || '用户')
const avatarText = computed(() => displayName.value.slice(0, 1))

const mini = ref(localStorage.getItem('kb-rail-mini') === '1')
function toggleMini() {
  mini.value = !mini.value
  localStorage.setItem('kb-rail-mini', mini.value ? '1' : '0')
}

const theme = ref(localStorage.getItem('kb-theme') === 'dark' ? 'dark' : 'light')
function applyTheme() {
  document.documentElement.dataset.theme = theme.value
  document.documentElement.classList.toggle('dark', theme.value === 'dark')
}
function setTheme(day: boolean) {
  theme.value = day ? 'light' : 'dark'
  localStorage.setItem('kb-theme', theme.value)
  applyTheme()
}
function toggleTheme() {
  setTheme(theme.value === 'dark')
}

const navItems = [
  { path: '/dashboard', label: '工作台', icon: Monitor },
  { path: '/kb', label: '知识库', icon: Collection },
  { path: '/chat', label: '智能问答', icon: ChatDotRound },
  { path: '/history', label: '提问历史', icon: Clock },
]
const adminItems = [
  { path: '/admin', label: '后台概览', icon: DataAnalysis },
  { path: '/admin/eval', label: '评估可视化', icon: Star },
  { path: '/admin/users', label: '用户管理', icon: User },
  { path: '/admin/logs', label: '操作日志', icon: Setting },
]
const quickViews = [
  { key: 'all', label: '全部', icon: Collection },
  { key: 'mine', label: '我拥有的', icon: Star },
  { key: 'pending', label: '待处理', icon: Timer },
  { key: 'recent', label: '最近活跃', icon: TrendCharts },
]

const activePath = computed(() => {
  const all = [...navItems, ...(isAdmin.value ? adminItems : [])]
  let best = ''
  for (const item of all) {
    if ((route.path === item.path || route.path.startsWith(item.path + '/')) && item.path.length > best.length) {
      best = item.path
    }
  }
  return best
})
function isActive(path: string) {
  return activePath.value === path
}
const flushMain = computed(() => route.path === '/chat' || route.path === '/kb')
function go(path: string) {
  router.push(path)
}
function goView(key: string) {
  router.push({ path: '/kb', query: { view: key } })
}

const kbCounts = ref<Record<string, number>>({ all: 0, mine: 0, pending: 0, recent: 0 })
function timeOf(t: any) {
  return new Date(String(t || '').replace(' ', 'T')).getTime() || 0
}
async function loadKbCounts() {
  try {
    const res = await kbApi.list({ pageNum: 1, pageSize: 200 })
    const rows: any[] = res.data.list || []
    kbCounts.value = {
      all: res.data.total ?? rows.length,
      mine: rows.filter((k) => ['OWNER', 'KB_ADMIN', 'ADMIN'].includes(k.myRole)).length,
      pending: kbCounts.value.pending,
      recent: rows.filter((k) => timeOf(k.updateTime) > 0 && Date.now() - timeOf(k.updateTime) <= 7 * 86400000).length,
    }
  } catch {
    // 统计失败不阻塞导航
  }
}
watch(
  () => route.path,
  (p) => {
    if (p === '/kb') loadKbCounts()
  }
)

const pending = ref<any[]>([])
const showNotify = ref(false)
const pendingCount = computed(() => pending.value.length)
let notifyTimer: number | undefined

let pendingReady = false
async function loadPending() {
  try {
    const r = await kbApi.pendingJoinRequests()
    pending.value = r.data || []
  } catch {
    // 网络抖动时保留上一次数据，避免徽标闪回 0
  }
}

async function refreshPending(notify = false) {
  const before = pending.value.length
  await loadPending()
  if (notify && pendingReady && pending.value.length > before) {
    ElMessage.info(`有 ${pending.value.length - before} 条新的加入申请`)
  }
  kbCounts.value.pending = pending.value.length
  pendingReady = true
}

async function doApprove(p: any) {
  await kbApi.reviewJoin(p.requestId, true)
  ElMessage.success(`已同意 ${p.username} 加入「${p.kbName}」`)
  await refreshPending()
}

async function doReject(p: any) {
  await kbApi.reviewJoin(p.requestId, false)
  ElMessage.info('已拒绝')
  await refreshPending()
}

function handleCommand(cmd: string) {
  if (cmd !== 'logout') return
  ElMessageBox.confirm('确定要退出登录吗？', '提示', { type: 'warning' })
    .then(async () => {
      try {
        await authApi.logout()
      } catch {
        // 吊销失败也要清本地
      }
      userStore.logout()
    })
    .catch(() => {})
}

onMounted(async () => {
  applyTheme()
  if (!userStore.userInfo && userStore.isLoggedIn) {
    try {
      await userStore.fetchMe()
    } catch {
      // ignore
    }
  }
  loadKbCounts()
  await refreshPending()
  notifyTimer = window.setInterval(() => {
    if (!document.hidden) refreshPending(true)
  }, 30000)
})

onBeforeUnmount(() => {
  if (notifyTimer) window.clearInterval(notifyTimer)
})
</script>



<style scoped>
.app {
  display: grid;
  grid-template-columns: 244px minmax(0, 1fr);
  height: 100vh;
  overflow: hidden;
  background: var(--kb-bg);
  color: var(--kb-ink);
}
.app[data-rail='mini'] {
  grid-template-columns: 68px minmax(0, 1fr);
}
.rail {
  display: flex;
  flex-direction: column;
  min-height: 0;
  background: var(--kb-panel);
  border-right: 1px solid var(--kb-line);
}
.rail-head {
  height: 54px;
  flex: none;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 0 12px;
}
.brand-mark {
  width: 32px;
  height: 32px;
  flex: none;
  border-radius: 10px;
  background: var(--kb-accent-soft, rgba(140, 164, 196, 0.14));
  color: var(--kb-accent-ink, #a9c0da);
  display: grid;
  place-items: center;
  transition: background 0.22s ease, transform 0.16s ease;
}
.brand-mark:hover {
  background: var(--kb-hover);
}
.brand-mark:active {
  transform: scale(0.97);
}
.brand-name {
  font-size: 14px;
  font-weight: 650;
  white-space: nowrap;
}
.rail-toggle {
  margin-left: auto;
}
.icon-btn {
  width: 30px;
  height: 30px;
  flex: none;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--kb-muted);
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.icon-btn:hover {
  background: var(--kb-hover);
  color: var(--kb-ink);
}
.nav {
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 2px 10px 8px;
}
.nav-item {
  height: 33px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 0 9px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--kb-ink-2);
  font-size: 13.5px;
  font-family: inherit;
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.15s, color 0.15s;
}
.nav-item:hover {
  background: var(--kb-hover);
  color: var(--kb-ink);
}
.nav-item.active {
  background: var(--kb-accent-soft);
  color: var(--kb-accent-ink);
  font-weight: 600;
}
.rail-sec {
  padding: 6px 16px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.04em;
  color: var(--kb-faint);
}
.rail-sep {
  height: 1px;
  margin: 2px 16px 8px;
  background: var(--kb-line);
}
.views {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 1px;
  padding: 0 10px 10px;
}
.view-item {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 7px 9px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  color: var(--kb-ink-2);
  font-size: 13px;
  font-family: inherit;
  text-align: left;
  cursor: pointer;
  white-space: nowrap;
}
.view-item:hover {
  background: var(--kb-hover);
  color: var(--kb-ink);
}
.view-item.active {
  background: var(--kb-sel);
  color: var(--kb-ink);
  font-weight: 600;
}
.vn {
  margin-left: auto;
  min-width: 18px;
  padding: 0 5px;
  border-radius: 6px;
  background: var(--kb-hover);
  color: var(--kb-faint);
  font-size: 11px;
  line-height: 16px;
  text-align: center;
}
.rail-foot {
  flex: none;
  padding: 8px 10px;
  border-top: 1px solid var(--kb-line);
}
.me {
  width: 100%;
  height: 38px;
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 0 6px;
  border: 0;
  border-radius: 9px;
  background: transparent;
  cursor: pointer;
  font-family: inherit;
}
.me:hover {
  background: var(--kb-hover);
}
.avatar {
  width: 27px;
  height: 27px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--kb-accent-soft);
  color: var(--kb-accent-ink);
  font-size: 12px;
  font-weight: 600;
}
.me-text {
  min-width: 0;
  flex: 1;
  text-align: left;
}
.me-name {
  display: block;
  font-size: 13px;
  font-weight: 600;
  color: var(--kb-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.me-role {
  display: block;
  font-size: 11px;
  color: var(--kb-faint);
}
.shell {
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}
.topbar {
  height: 54px;
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 16px;
  background: var(--kb-panel);
  border-bottom: 1px solid var(--kb-line);
}
.spacer {
  flex: 1;
}
.main-content {
  padding: 20px;
  background: var(--kb-bg);
  overflow-y: auto;
}
.main-content.flush {
  padding: 0;
}
.app[data-rail='mini'] .nav {
  padding-inline: 0;
  align-items: center;
}
.app[data-rail='mini'] .nav-item {
  width: 40px;
  justify-content: center;
  padding: 0;
}
.app[data-rail='mini'] .rail-head {
  justify-content: center;
  padding: 0;
}
.app[data-rail='mini'] .rail-foot {
  display: flex;
  justify-content: center;
}
.app[data-rail='mini'] .me {
  justify-content: center;
  padding: 0;
}
.notify-item {
  padding: 10px 0;
  border-bottom: 1px solid var(--kb-line);
}
.notify-head {
  display: flex;
  align-items: center;
  gap: 8px;
}
.notify-sub {
  font-size: 12px;
  color: var(--kb-muted);
}
.notify-reason {
  margin: 6px 0;
  font-size: 13px;
  color: var(--kb-ink-2);
}
.notify-ops {
  display: flex;
  gap: 8px;
}
.fade-enter-active,
.fade-leave-active {
  transition: opacity 0.15s ease;
}
.fade-enter-from,
.fade-leave-to {
  opacity: 0;
}
</style>

<style>
.el-card {
  border: none;
  border-radius: 8px;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.06), 0 4px 12px rgba(15, 23, 42, 0.06) !important;
}
.el-card__header {
  font-weight: 600;
}
.el-form-item {
  margin-bottom: 18px;
}
</style>
