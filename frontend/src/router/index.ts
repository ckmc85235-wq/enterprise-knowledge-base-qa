import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'

const routes: RouteRecordRaw[] = [
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/Login.vue'),
    meta: { public: true, title: '登录' },
  },
  {
    path: '/',
    component: () => import('@/components/Layout.vue'),
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'Dashboard',
        component: () => import('@/views/Dashboard.vue'),
        meta: { title: '工作台', group: '业务功能' },
      },
      {
        path: 'kb',
        name: 'KbList',
        component: () => import('@/views/kb/KbList.vue'),
        meta: { title: '知识库', group: '业务功能' },
      },
      {
        path: 'kb/:kbId/documents',
        name: 'DocumentList',
        component: () => import('@/views/document/DocumentList.vue'),
        meta: { title: '文档管理', group: '业务功能' },
      },
      {
        path: 'chat',
        name: 'Chat',
        component: () => import('@/views/ChatView.vue'),
        meta: { title: '智能问答', group: '业务功能' },
      },
      {
        path: 'history',
        name: 'History',
        component: () => import('@/views/HistoryView.vue'),
        meta: { title: '提问历史', group: '业务功能' },
      },
      {
        path: 'admin',
        name: 'Admin',
        component: () => import('@/views/admin/AdminDashboard.vue'),
        meta: { title: '后台概览', group: '评测分析', roles: ['ADMIN'] },
      },
      {
        path: 'admin/users',
        name: 'AdminUsers',
        component: () => import('@/views/admin/AdminUsers.vue'),
        meta: { title: '用户管理', group: '系统管理', roles: ['ADMIN'] },
      },
      {
        path: 'admin/eval',
        name: 'AdminEval',
        component: () => import('@/views/admin/AdminEval.vue'),
        meta: { title: '评估可视化', group: '评测分析', roles: ['ADMIN'] },
      },
      {
        path: 'admin/logs',
        name: 'AdminLogs',
        component: () => import('@/views/admin/AdminLogs.vue'),
        meta: { title: '操作日志', group: '系统管理', roles: ['ADMIN'] },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/NotFound.vue'),
    meta: { public: true, title: '404' },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
})

router.beforeEach((to, _from, next) => {
  // 离开聊天页时强制掐断在途 SSE：不依赖组件生命周期，守卫一定会执行
  if (_from.path.startsWith('/chat') && !to.path.startsWith('/chat')) {
    ;(window as any).__forceAbortChat?.()
  }
  const token = localStorage.getItem('token')
  if (to.meta.public) {
    next()
  } else if (!token) {
    next({ path: '/login', query: { redirect: to.fullPath } })
  } else {
    const roles = (to.meta.roles as string[]) || []
    if (roles.length > 0) {
      try {
        const payload = JSON.parse(atob(token.split('.')[1]))
        if (!roles.includes(payload.role)) {
          next('/dashboard')
          return
        }
      } catch {
        localStorage.removeItem('token')
        next('/login')
        return
      }
    }
    next()
  }
})

router.afterEach((to) => {
  const title = (to.meta.title as string) || '知识库问答系统'
  document.title = title === '智能问答' ? '知识库' : `${title} · 知识库`
})

export default router
