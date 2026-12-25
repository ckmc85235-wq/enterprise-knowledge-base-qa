<template>
  <div class="page">
    <div class="wrap">
      <div class="pagehead">
        <div>
          <h1>知识库 <span class="cnt">{{ total }}</span></h1>
          <p class="sub">把文档组织成可检索、可溯源的知识单元，供智能问答引用。</p>
        </div>
        <el-button v-if="canCreate" type="primary" @click="openCreate">
          <el-icon><Plus /></el-icon>
          <span>创建知识库</span>
        </el-button>
      </div>

      <div v-if="total > 0" class="stats">
        <div class="stat">
          <span class="ic"><el-icon><Collection /></el-icon></span>
          <span><b>{{ total }}</b><span>知识库</span></span>
        </div>
        <div v-if="docTotalAccurate" class="stat">
          <span class="ic blue"><el-icon><Document /></el-icon></span>
          <span><b>{{ docTotal }}</b><span>文档总数</span></span>
        </div>
      </div>

      <div class="toolbar">
        <div class="search">
          <el-icon><Search /></el-icon>
          <input v-model="keyword" type="search" placeholder="搜索名称或简介…" @keyup.enter="load" />
        </div>
        <el-select v-model="visFilter" size="small" style="width: 118px">
          <el-option label="全部可见性" value="all" />
          <el-option label="公开" value="PUBLIC" />
          <el-option label="私有" value="PRIVATE" />
        </el-select>
        <el-select v-model="roleFilter" size="small" style="width: 108px">
          <el-option label="全部角色" value="all" />
          <el-option label="所有者" value="owner" />
          <el-option label="管理员" value="admin" />
          <el-option label="编辑者" value="editor" />
          <el-option label="只读" value="viewer" />
        </el-select>
        <el-select v-model="sort" size="small" style="width: 120px">
          <el-option label="最近更新" value="updated" />
          <el-option label="名称" value="name" />
          <el-option label="文档数" value="docs" />
        </el-select>
        <div class="seg">
          <button :class="{ on: view === 'grid' }" title="卡片视图" @click="view = 'grid'">
            <el-icon><Grid /></el-icon>
          </button>
          <button :class="{ on: view === 'table' }" title="列表视图" @click="view = 'table'">
            <el-icon><List /></el-icon>
          </button>
        </div>
        <el-button size="small" @click="load">刷新</el-button>
      </div>

      <div v-loading="loading" class="body">
        <div v-if="!filteredList.length && !loading" class="empty">
          <el-icon :size="34"><Collection /></el-icon>
          <p>{{ keyword ? '没有匹配的知识库' : '还没有知识库，先创建一个' }}</p>
        </div>

        <div v-else-if="view === 'grid'" class="grid">
          <article v-for="k in pagedList" :key="k.id" class="card" @click="openDrawer(k)">
            <span class="spine" :style="{ background: colorOf(k.id) }" />
            <div class="top">
              <span class="kicon" :style="iconStyle(k)">
                <el-icon><component :is="iconOf(k)" /></el-icon>
              </span>
              <div class="tt">
                <div class="name" :title="k.name">{{ k.name }}</div>
                <div class="desc" :title="k.description">{{ k.description || '暂无简介' }}</div>
              </div>
            </div>
            <div class="meta">
              <span class="badge" :class="k.visibility === 'PUBLIC' ? 'pub' : 'priv'">
                {{ k.visibility === 'PUBLIC' ? '公开' : '私有' }}
              </span>
              <span class="badge role">{{ roleLabel(k.myRole) }}</span>
              <span class="docs"><b>{{ k.documentCount || 0 }}</b> 篇文档</span>
            </div>
            <div class="foot">
              <span class="owner">
                <span class="av" :style="{ background: colorOf(k.id) }">{{ (k.ownerName || '未').slice(0, 1) }}</span>
                <span class="oname">{{ k.ownerName || '未知用户' }}</span>
              </span>
              <span class="time">{{ ago(k.updateTime) }}</span>
              <span class="acts" @click.stop>
                <el-dropdown trigger="click" placement="bottom-end" @command="(cmd: string) => onCardCommand(cmd, k)">
                  <button class="more-btn" title="更多操作" aria-label="更多操作">
                    <el-icon><MoreFilled /></el-icon>
                  </button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="docs"><el-icon><Document /></el-icon>管理文档</el-dropdown-item>
                      <el-dropdown-item command="chat"><el-icon><ChatDotRound /></el-icon>进入问答</el-dropdown-item>
                      <el-dropdown-item command="detail"><el-icon><InfoFilled /></el-icon>查看详情</el-dropdown-item>
                      <el-dropdown-item v-if="canManage(k)" command="edit"><el-icon><Edit /></el-icon>编辑信息</el-dropdown-item>
                      <el-dropdown-item v-if="canManage(k)" command="delete" divided><el-icon><Delete /></el-icon>删除知识库</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </span>
            </div>
            <div v-if="k.myRole === 'PUBLIC'" class="join" @click.stop>
              <span v-if="joinStatus[k.id] === 'PENDING'" class="waiting">申请待审批</span>
              <button v-else class="joinbtn" @click="applyJoin(k)">申请加入</button>
            </div>
          </article>
        </div>

        <template v-else>
          <div v-if="selectedRows.length" class="bulkbar">
            <span class="bulkcount">已选 {{ selectedRows.length }} 项</span>
            <button class="bulkbtn" @click="clearSelection">取消选择</button>
            <button class="bulkbtn danger" @click="removeSelected">删除</button>
          </div>
          <el-table
            ref="tableRef"
            :data="pagedList"
            class="kb-table"
            row-key="id"
            :border="false"
            @selection-change="onSelectionChange"
          >
            <el-table-column type="selection" width="42" />
            <el-table-column label="名称" min-width="180">
              <template #default="{ row }">
                <div class="tname">
                  <span class="sp" :style="{ background: colorOf(row) }" />
                  <span class="ticon" :style="iconStyle(row)">
                    <el-icon><component :is="iconOf(row)" /></el-icon>
                  </span>
                  <span class="tlabel" :title="row.name">{{ row.name }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="简介" min-width="180" show-overflow-tooltip>
              <template #default="{ row }">{{ row.description || '—' }}</template>
            </el-table-column>
            <el-table-column label="可见性" width="88">
              <template #default="{ row }">
                <span class="tag" :class="row.visibility === 'PUBLIC' ? 'tag-pub' : 'tag-priv'">
                  {{ row.visibility === 'PUBLIC' ? '公开' : '私有' }}
                </span>
              </template>
            </el-table-column>
            <el-table-column label="我的角色" width="96">
              <template #default="{ row }">
                <span class="tag" :class="roleClass(row.myRole)">{{ roleLabel(row.myRole) }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="documentCount" label="文档" width="64" />
            <el-table-column label="所有者" width="96">
              <template #default="{ row }">{{ row.ownerName || '未知用户' }}</template>
            </el-table-column>
            <el-table-column label="申请" width="64">
              <template #default="{ row }">
                <span v-if="pendingMap[row.id]" class="tag tag-req">{{ pendingMap[row.id] }}</span>
                <span v-else class="dim">—</span>
              </template>
            </el-table-column>
            <el-table-column label="更新" width="88">
              <template #default="{ row }">{{ ago(row.updateTime) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="160" fixed="right">
              <template #default="{ row }">
                <el-button link @click="goDocs(row.id)">文档</el-button>
                <el-button link @click="goChat(row.id)">问答</el-button>
                <el-dropdown trigger="click" @command="(cmd: string) => onCardCommand(cmd, row)">
                  <button class="more-link">更多<el-icon><ArrowDown /></el-icon></button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="detail"><el-icon><InfoFilled /></el-icon>查看详情</el-dropdown-item>
                      <el-dropdown-item v-if="canManage(row)" command="edit"><el-icon><Edit /></el-icon>编辑信息</el-dropdown-item>
                      <el-dropdown-item v-if="canManage(row)" command="delete" divided><el-icon><Delete /></el-icon>删除知识库</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>
            </el-table-column>
          </el-table>
        </template>

        <div v-if="view === 'table' && filteredList.length" class="tfoot">
          <span>共 {{ filteredList.length }} 条 · 第 {{ pageNum }}/{{ pageCount }} 页</span>
          <el-pagination
            background
            layout="sizes, prev, pager, next"
            :total="filteredList.length"
            :page-sizes="[8, 12, 20]"
            v-model:page-size="pageSize"
            v-model:current-page="pageNum"
          />
        </div>
        <el-pagination
          v-else-if="filteredList.length > pageSize"
          class="pager"
          background
          layout="prev, pager, next"
          :total="filteredList.length"
          :page-size="pageSize"
          v-model:current-page="pageNum"
        />
      </div>
    </div>

    <el-drawer v-model="drawerOpen" :size="440" :with-header="false">
      <div v-if="current" class="dwrap">
        <div class="dhead">
          <span class="kicon lg" :style="iconStyle(current)">
            <el-icon><component :is="iconOf(current)" /></el-icon>
          </span>
          <div class="dtt">
            <div class="dname">{{ current.name }}</div>
            <div class="dsub">{{ current.documentCount || 0 }} 篇文档 · {{ current.ownerName || '—' }} · {{ ago(current.updateTime) }}</div>
          </div>
          <button class="iconbtn" @click="drawerOpen = false"><el-icon><Close /></el-icon></button>
        </div>
        <div class="dtabs">
          <button :class="{ on: tab === 'docs' }" @click="tab = 'docs'">文档</button>
          <button v-if="canManage(current)" :class="{ on: tab === 'members' }" @click="tab = 'members'; loadMembers()">
              成员<span v-if="members.length" class="tcount"> ({{ members.length }})</span>
            </button>
          <button :class="{ on: tab === 'feed' }" @click="tab = 'feed'; loadFeed()">动态</button>
        </div>
        <div class="dbody">
          <template v-if="tab === 'docs'">
            <div class="dsecrow">
              <span class="dsec">文档 · {{ docs.length }}</span>
              <el-dropdown
                v-if="canEdit(current)"
                split-button
                size="small"
                class="upload-split"
                :disabled="uploading"
                @click="pickUpload"
                @command="onUploadCommand"
              >
                <el-icon><Upload /></el-icon>
                <span>{{ uploading ? '上传中…' : '上传文档' }}</span>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item command="normal">
                      <el-icon style="margin-right: 6px"><Document /></el-icon>普通文档解析
                    </el-dropdown-item>
                    <el-dropdown-item command="ocr">
                      <el-icon style="margin-right: 6px"><Camera /></el-icon>扫描件 OCR 识别
                    </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
              <input
                ref="fileInput"
                type="file"
                accept=".pdf,.docx,.doc,.md,.txt"
                hidden
                @change="onFilePicked"
              />
              <input ref="ocrInput" type="file" accept=".pdf" hidden @change="onOcrPicked" />
            </div>
            <div v-if="docsLoading" class="dhint">正在读取文档目录…</div>
            <div v-else-if="!docs.length" class="dhint">该知识库还没有文档</div>
            <div v-for="d in docs" v-else :key="d.id" class="docrow">
              <span class="ft">{{ (d.fileType || 'DOC').toUpperCase().slice(0, 4) }}</span>
              <span class="dt">
                <span class="dn" :title="d.title || d.fileName">{{ d.title || d.fileName }}</span>
                <span class="dm">
                  {{ sizeText(d.fileSize) }} · {{ ago(d.updateTime) }}
                  <template v-if="parseLabel(d.parseStatus)"> · {{ parseLabel(d.parseStatus) }}</template>
                </span>
              </span>
            </div>
          </template>

          <template v-else-if="tab === 'members'">
            <div v-if="joinReqs.length" class="dsec">待处理申请 · {{ joinReqs.length }}</div>
            <div v-for="r in joinReqs" :key="r.id" class="reqrow">
              <span class="rt"><b>{{ r.realName || r.username }}</b><span>{{ r.reason || '未填写理由' }}</span></span>
              <button class="btn sm" @click="review(r, true)">通过</button>
              <button class="btn sm ghost" @click="review(r, false)">拒绝</button>
            </div>
            <div class="dsec">成员 · {{ members.length }}</div>
            <div v-for="m in members" :key="m.userId" class="memrow">
              <span class="av">{{ (m.realName || m.username || '?').slice(0, 1) }}</span>
              <span class="mt"><span class="mn">{{ m.realName || m.username }}</span><span class="mr">{{ roleLabel(m.role) }}</span></span>
            </div>
            <button v-if="canManage(current)" class="btn sm" style="margin-top: 10px" @click="openMembers(current)">管理成员</button>
          </template>

          <template v-else>
            <div class="dsec">最近动态</div>
            <div v-if="feedLoading" class="dhint">正在读取动态…</div>
            <div v-else-if="!feed.length" class="dhint">暂无动态</div>
            <div v-for="(a, i) in feed" :key="i" class="feedrow">
              <span class="fdot" :class="`f-${a.type}`" />
              <span class="fbody">
                <span class="ftitle">{{ a.title }}</span>
                <span v-if="a.detail" class="fdetail">{{ a.detail }}</span>
                <span class="ftime">{{ a.timeLabel || ago(a.time) }}</span>
              </span>
            </div>
          </template>
        </div>
        <div class="dfoot">
          <el-button type="primary" @click="goChat(current.id)">进入问答</el-button>
          <el-button v-if="canManage(current)" @click="openEdit(current)">编辑</el-button>
        </div>
      </div>
    </el-drawer>

    <el-drawer v-model="dialogVisible" :size="460" :with-header="false">
      <div class="ed">
        <div class="edhead">
          <div>
            <div class="edtitle">{{ editingId ? '编辑知识库' : '创建知识库' }}</div>
            <div class="edsub">一个新的知识单元</div>
          </div>
          <button class="edclose" aria-label="关闭" @click="dialogVisible = false">
            <el-icon><Close /></el-icon>
          </button>
        </div>

        <div class="pv">
          <span class="pv-spine" :style="{ background: form.themeColor }" />
          <span class="pv-icon" :style="{ background: form.themeColor + '14', color: form.themeColor }">
            <el-icon><component :is="ICON_MAP[form.icon] || Folder" /></el-icon>
          </span>
          <div class="pv-tt">
            <div class="pv-name">{{ form.name || '未命名知识库' }}</div>
            <div class="pv-desc">{{ form.description || '暂无简介' }}</div>
          </div>
          <span class="pv-badge">{{ form.visibility === 'PUBLIC' ? '公开' : '私有' }}</span>
        </div>

        <div class="field">
          <label>名称</label>
          <el-input v-model="form.name" placeholder="例如：产品文档库" @keyup.enter="save" />
        </div>
        <div class="field">
          <label>简介</label>
          <el-input v-model="form.description" type="textarea" :rows="2" placeholder="一句话说明这个库收录什么" />
        </div>
        <div class="field">
          <label>可见性</label>
          <div class="vseg">
            <button :class="{ on: form.visibility === 'PRIVATE' }" @click="form.visibility = 'PRIVATE'">
              <el-icon><Lock /></el-icon><span>私有</span>
            </button>
            <button :class="{ on: form.visibility === 'PUBLIC' }" @click="form.visibility = 'PUBLIC'">
              <el-icon><View /></el-icon><span>公开</span>
            </button>
          </div>
        </div>
        <div class="field">
          <label>主题色</label>
          <div class="swatches">
            <button
              v-for="c in THEME_COLORS"
              :key="c"
              :class="{ on: form.themeColor === c }"
              :style="{ background: c }"
              :aria-label="c"
              @click="form.themeColor = c"
            />
          </div>
        </div>
        <div class="field">
          <label>图标</label>
          <div class="icopick">
            <button
              v-for="i in ICON_OPTIONS"
              :key="i.key"
              :class="{ on: form.icon === i.key }"
              :aria-label="i.key"
              @click="form.icon = i.key"
            >
              <el-icon><component :is="i.comp" /></el-icon>
            </button>
          </div>
        </div>

        <div class="edfoot">
          <el-button @click="dialogVisible = false">取消</el-button>
          <el-button type="primary" :loading="saving" @click="save">保存</el-button>
        </div>
      </div>
    </el-drawer>

    <el-dialog v-model="memberVisible" title="成员授权" width="560px">
      <div class="member-add">
        <el-input v-model="memberName" placeholder="用户名" style="width: 180px" />
        <el-select v-model="memberRole" style="width: 150px">
          <el-option label="只读 VIEWER" value="VIEWER" />
          <el-option label="编辑者 EDITOR" value="EDITOR" />
          <el-option label="管理员 KB_ADMIN" value="KB_ADMIN" />
        </el-select>
        <el-button type="primary" @click="addMember">添加</el-button>
      </div>
      <el-table :data="members" size="small">
        <el-table-column prop="username" label="用户名" />
        <el-table-column prop="realName" label="姓名" />
        <el-table-column label="角色">
          <template #default="{ row }">{{ roleLabel(row.role) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90">
          <template #default="{ row }">
            <el-button link type="danger" @click="removeMember(row.userId)">移除</el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { documentApi, kbApi } from '@/api'
import { useUserStore } from '@/stores/user'
import {
  ArrowDown,
  ChatDotRound,
  Close,
  Collection,
  DataAnalysis,
  Delete,
  Document,
  Edit,
  Files,
  Folder,
  Grid,
  InfoFilled,
  List,
  Lock,
  MoreFilled,
  Notebook,
  Plus,
  Reading,
  Search,
  Star,
  Upload,
  Camera,
  View,
} from '@element-plus/icons-vue'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const canCreate = computed(() => userStore.hasRole('ADMIN') || (userStore.userInfo as any)?.canCreateKb === true)

const loading = ref(false)
const list = ref<any[]>([])
const total = ref(0)
const pageNum = ref(1)
const pageSize = ref(12)
const keyword = ref('')
const sort = ref<'updated' | 'name' | 'docs'>('updated')
const view = ref<'grid' | 'table'>('grid')
const visFilter = ref<'all' | 'PUBLIC' | 'PRIVATE'>('all')
const roleFilter = ref<'all' | 'owner' | 'admin' | 'editor' | 'viewer' | 'public'>('all')

const docTotal = computed(() => list.value.reduce((s, k) => s + (k.documentCount || 0), 0))
const docTotalAccurate = computed(() => total.value > 0 && list.value.length === total.value)

const viewKey = computed(() => String(route.query.view || 'all'))
const filteredList = computed(() => {
  let rows = [...list.value]
  const kw = keyword.value.trim().toLowerCase()
  if (kw) rows = rows.filter((k) => `${k.name || ''}${k.description || ''}`.toLowerCase().includes(kw))
  if (viewKey.value === 'mine') rows = rows.filter((k) => ['OWNER', 'KB_ADMIN', 'ADMIN'].includes(k.myRole))
  if (viewKey.value === 'pending') rows = rows.filter((k) => (pendingMap.value[k.id] || 0) > 0)
  if (viewKey.value === 'recent') rows = rows.filter((k) => withinDays(k.updateTime, 7))
  if (visFilter.value !== 'all') rows = rows.filter((k) => k.visibility === visFilter.value)
  if (roleFilter.value !== 'all') rows = rows.filter((k) => roleKey(k.myRole) === roleFilter.value)
  const cmp = sort.value
  rows.sort((a, b) => {
    if (cmp === 'name') return String(a.name || '').localeCompare(String(b.name || ''), 'zh')
    if (cmp === 'docs') return (b.documentCount || 0) - (a.documentCount || 0)
    return timeOf(b.updateTime) - timeOf(a.updateTime)
  })
  return rows
})
const pageCount = computed(() => Math.max(1, Math.ceil(filteredList.value.length / pageSize.value)))
const pagedList = computed(() =>
  filteredList.value.slice((pageNum.value - 1) * pageSize.value, pageNum.value * pageSize.value)
)
watch([keyword, sort, viewKey, visFilter, roleFilter, pageSize], () => {
  pageNum.value = 1
})

function timeOf(t: any) {
  return new Date(String(t || '').replace(' ', 'T')).getTime() || 0
}
function withinDays(t: any, days: number) {
  const ts = timeOf(t)
  return ts > 0 && Date.now() - ts <= days * 86400000
}
function ago(t: any) {
  const ts = timeOf(t)
  if (!ts) return '刚刚'
  const d = Date.now() - ts
  if (d < 3600000) return Math.max(1, Math.round(d / 60000)) + ' 分钟前'
  if (d < 86400000) return Math.round(d / 3600000) + ' 小时前'
  if (d < 7 * 86400000) return Math.round(d / 86400000) + ' 天前'
  if (d < 30 * 86400000) return Math.round(d / (7 * 86400000)) + ' 周前'
  if (d < 365 * 86400000) return Math.round(d / (30 * 86400000)) + ' 个月前'
  return Math.round(d / (365 * 86400000)) + ' 年前'
}
function sizeText(n?: number) {
  if (!n) return '—'
  if (n < 1024) return n + ' B'
  if (n < 1048576) return (n / 1024).toFixed(0) + ' KB'
  return (n / 1048576).toFixed(1) + ' MB'
}
const THEME_COLORS = ['#5b5bd6', '#2563eb', '#0d9488', '#16a34a', '#ea580c', '#dc2626', '#db2777', '#7c3aed']
const ICON_OPTIONS = [
  { key: 'folder', comp: Folder },
  { key: 'book', comp: Collection },
  { key: 'doc', comp: Document },
  { key: 'read', comp: Reading },
  { key: 'note', comp: Notebook },
  { key: 'files', comp: Files },
  { key: 'chart', comp: DataAnalysis },
  { key: 'star', comp: Star },
]
const ICON_MAP: Record<string, any> = Object.fromEntries(ICON_OPTIONS.map((i) => [i.key, i.comp]))

/** 老数据没有 themeColor 时按 id 哈希回退，保持与改造前一致 */
function colorOf(row: any) {
  const theme = row && typeof row === 'object' ? row.themeColor : null
  if (typeof theme === 'string' && /^#[0-9a-fA-F]{6}$/.test(theme)) return theme
  const id = row && typeof row === 'object' ? row.id : row
  return THEME_COLORS[Math.abs(Number(id) || 0) % THEME_COLORS.length]
}
function iconOf(row: any) {
  return ICON_MAP[row?.icon || ''] || Folder
}
function iconStyle(row: any) {
  const c = colorOf(row)
  return { background: `${c}14`, color: c }
}
function roleKey(role?: string) {
  if (role === 'OWNER') return 'owner'
  if (role === 'ADMIN' || role === 'KB_ADMIN') return 'admin'
  if (role === 'EDITOR') return 'editor'
  if (role === 'VIEWER') return 'viewer'
  return 'public'
}
function roleClass(role?: string) {
  return `tag-${roleKey(role)}`
}
function roleLabel(role?: string) {
  const map: Record<string, string> = {
    OWNER: '所有者',
    ADMIN: '管理员',
    KB_ADMIN: '管理员',
    EDITOR: '编辑者',
    VIEWER: '只读',
    PUBLIC: '未加入',
  }
  return map[role || ''] || role || '—'
}
function canManage(row: any) {
  return ['OWNER', 'ADMIN', 'KB_ADMIN'].includes(row.myRole)
}

async function load() {
  loading.value = true
  try {
    const res = await kbApi.list({ pageNum: 1, pageSize: 200, keyword: '' })
    list.value = res.data.list || []
    total.value = res.data.total || list.value.length
    loadPendingCounts()
  } finally {
    loading.value = false
  }
}

const pendingMap = ref<Record<number, number>>({})
async function loadPendingCounts() {
  try {
    const res = await kbApi.pendingJoinRequests()
    const map: Record<number, number> = {}
    for (const r of res.data || []) {
      map[r.kbId] = (map[r.kbId] || 0) + 1
    }
    pendingMap.value = map
  } catch {
    pendingMap.value = {}
  }
}

const tableRef = ref<any>(null)
const selectedRows = ref<any[]>([])
function onSelectionChange(rows: any[]) {
  selectedRows.value = rows
}
function clearSelection() {
  tableRef.value?.clearSelection()
  selectedRows.value = []
}
async function removeSelected() {
  const rows = selectedRows.value.slice()
  if (!rows.length) return
  try {
    await ElMessageBox.confirm(`删除选中的 ${rows.length} 个知识库？文档和索引会一并清理。`, '确认', {
      type: 'warning',
    })
  } catch {
    return
  }
  let ok = 0
  for (const row of rows) {
    try {
      await kbApi.delete(row.id)
      ok++
    } catch {
      /* 单条失败继续处理剩余项 */
    }
  }
  ElMessage[ok === rows.length ? 'success' : 'warning'](`已删除 ${ok}/${rows.length} 个知识库`)
  clearSelection()
  load()
}

const dialogVisible = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  name: '',
  description: '',
  visibility: 'PRIVATE',
  icon: 'folder',
  themeColor: THEME_COLORS[0],
})
const saving = ref(false)
function openCreate() {
  editingId.value = null
  form.name = ''
  form.description = ''
  form.visibility = 'PRIVATE'
  form.icon = 'folder'
  form.themeColor = THEME_COLORS[0]
  dialogVisible.value = true
}
function openEdit(row: any) {
  editingId.value = row.id
  form.name = row.name
  form.description = row.description || ''
  form.visibility = row.visibility || 'PRIVATE'
  form.icon = row.icon || 'folder'
  form.themeColor = colorOf(row)
  dialogVisible.value = true
}
async function save() {
  if (!form.name.trim()) {
    ElMessage.warning('请填写名称')
    return
  }
  if (saving.value) return
  saving.value = true
  try {
    if (editingId.value) await kbApi.update(editingId.value, form)
    else await kbApi.create(form)
    dialogVisible.value = false
    ElMessage.success('已保存')
    load()
  } finally {
    saving.value = false
  }
}
async function remove(row: any) {
  try {
    await ElMessageBox.confirm(`删除知识库「${row.name}」？文档和索引会一并清理。`, '确认', { type: 'warning' })
  } catch {
    return
  }
  await kbApi.delete(row.id)
  ElMessage.success('已删除')
  drawerOpen.value = false
  load()
}
function goDocs(id: number) {
  router.push(`/kb/${id}/documents`)
}
function goChat(id: number) {
  router.push({ path: '/chat', query: { kbId: String(id) } })
}

const drawerOpen = ref(false)
const current = ref<any>(null)
const tab = ref<'docs' | 'members' | 'feed'>('docs')
const docs = ref<any[]>([])
const docsLoading = ref(false)
const members = ref<any[]>([])
const joinReqs = ref<any[]>([])
const feed = ref<any[]>([])
const feedLoading = ref(false)

async function openDrawer(k: any) {
  current.value = k
  tab.value = 'docs'
  drawerOpen.value = true
  docs.value = []
  feed.value = []
  if (canManage(k)) loadMemberCount(k.id)
  await loadDocs(k.id)
}

async function loadMemberCount(id: number) {
  try {
    const res = await kbApi.members(id)
    members.value = res.data || []
  } catch {
    members.value = []
  }
}

async function loadFeed() {
  if (!current.value) return
  feedLoading.value = true
  try {
    const res = await kbApi.activities(current.value.id)
    feed.value = res.data || []
  } catch {
    feed.value = []
  } finally {
    feedLoading.value = false
  }
}

async function loadDocs(id: number, silent = false) {
  if (!silent) docsLoading.value = true
  try {
    const res = await documentApi.list(id, { pageNum: 1, pageSize: 20 })
    docs.value = (res.data && (res.data.list || res.data)) || []
  } catch {
    if (!silent) docs.value = []
  } finally {
    if (!silent) docsLoading.value = false
  }
}

const PENDING_STATES = ['UPLOADED', 'PENDING', 'PARSING']
let docPollTimer: ReturnType<typeof setTimeout> | null = null

function stopDocPoll() {
  if (docPollTimer) {
    clearTimeout(docPollTimer)
    docPollTimer = null
  }
}

/** 上传后轮询解析状态，全部进入终态再停，并提示一次结果 */
function startDocPoll(id: number) {
  stopDocPoll()
  const startedAt = Date.now()
  let sawPending = true
  const tick = async () => {
    if (!current.value || current.value.id !== id) {
      docPollTimer = null
      return
    }
    await loadDocs(id, true)
    const pending = docs.value.some((d) => PENDING_STATES.includes(String(d.parseStatus || '')))
    if (pending) {
      sawPending = true
    }
    if (pending && Date.now() - startedAt < 180000) {
      docPollTimer = setTimeout(tick, 2000)
      return
    }
    docPollTimer = null
    if (!pending && sawPending) {
      const failed = docs.value.filter((d) => d.parseStatus === 'FAILED')
      if (failed.length) {
        ElMessage.warning(`${failed.length} 篇文档解析失败`)
      } else {
        ElMessage.success('文档解析完成')
      }
      await load()
      const fresh = list.value.find((x) => x.id === id)
      if (fresh) current.value = fresh
    }
  }
  docPollTimer = setTimeout(tick, 2000)
}

watch(drawerOpen, (open) => {
  if (!open) stopDocPoll()
})
onBeforeUnmount(() => {
  stopDocPoll()
  if (pendingTimer) clearInterval(pendingTimer)
})

const fileInput = ref<HTMLInputElement | null>(null)
const ocrInput = ref<HTMLInputElement | null>(null)
const uploading = ref(false)
const NORMAL_EXTS = ['.pdf', '.docx', '.doc', '.md', '.txt']
const MAX_UPLOAD_SIZE = 20 * 1024 * 1024
const MAX_OCR_SIZE = 100 * 1024 * 1024

function checkSize(file: File, ocr: boolean) {
  if (ocr) {
    if (file.size > MAX_OCR_SIZE) {
      ElMessage.warning('扫描件不能超过 100MB')
      return false
    }
    return true
  }
  if (file.size > MAX_UPLOAD_SIZE) {
    ElMessage.warning('普通文档不能超过 20MB，超过 20MB 的 PDF 请使用「扫描件 OCR 识别」')
    return false
  }
  return true
}

function pickUpload() {
  fileInput.value?.click()
}

function pickOcr() {
  ocrInput.value?.click()
}

function onUploadCommand(cmd: string) {
  if (cmd === 'ocr') pickOcr()
  else pickUpload()
}

async function uploadFile(file: File, ocr: boolean) {
  if (!current.value) return
  uploading.value = true
  try {
    if (ocr) {
      await documentApi.ocrUpload(current.value.id, file)
    } else {
      await documentApi.upload(current.value.id, file)
    }
    ElMessage.success(ocr ? '已提交 OCR 识别' : '已上传，正在解析')
    await loadDocs(current.value.id, true)
    await load()
    const fresh = list.value.find((x) => x.id === current.value?.id)
    if (fresh) current.value = fresh
    startDocPoll(current.value.id)
  } catch (err: any) {
    if (ocr && (err?.message || '').includes('含文本层')) {
      uploading.value = false
      try {
        await ElMessageBox.confirm('该 PDF 含文本层，是否为您自动转换为普通解析？', '提示', {
          confirmButtonText: '转换',
          cancelButtonText: '取消',
          type: 'warning',
        })
      } catch {
        return
      }
      await uploadFile(file, false)
      return
    }
    // 拦截器已经弹过中文提示的不再重复
    if (!err?.notified) {
      ElMessage.error(err?.message || (ocr ? 'OCR 上传失败' : '上传失败'))
    }
  } finally {
    uploading.value = false
  }
}

/** 抽屉内上传：只放行普通文档白名单，其余在前端直接拦掉 */
async function onFilePicked(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files && input.files[0]
  input.value = ''
  if (!file) return
  const lower = file.name.toLowerCase()
  if (!NORMAL_EXTS.some((ext) => lower.endsWith(ext))) {
    ElMessage.warning('仅支持 PDF / Word / Markdown / TXT')
    return
  }
  if (!checkSize(file, false)) return
  await uploadFile(file, false)
}

async function onOcrPicked(e: Event) {
  const input = e.target as HTMLInputElement
  const file = input.files && input.files[0]
  input.value = ''
  if (!file) return
  if (!file.name.toLowerCase().endsWith('.pdf')) {
    ElMessage.warning('OCR 仅支持 PDF 文件')
    return
  }
  if (!checkSize(file, true)) return
  await uploadFile(file, true)
}

function parseLabel(status?: string) {
  if (!status || status === 'PARSED' || status === 'SUCCESS') return ''
  if (status === 'UPLOADED' || status === 'PENDING') return '排队中'
  if (status === 'PARSING') return '解析中'
  if (status === 'FAILED') return '解析失败'
  if (status === 'TRUNCATED') return '已截断'
  return ''
}

/** 上传比管理权限宽一档：编辑者也能往库里加文档 */
function canEdit(row: any) {
  return ['OWNER', 'ADMIN', 'KB_ADMIN', 'EDITOR'].includes(row?.myRole)
}

function onCardCommand(cmd: string, k: any) {
  if (cmd === 'docs') goDocs(k.id)
  else if (cmd === 'chat') goChat(k.id)
  else if (cmd === 'edit') openEdit(k)
  else if (cmd === 'detail') openDrawer(k)
  else if (cmd === 'delete') remove(k)
}

async function loadMembers() {
  // 成员与申请列表都需要管理权限，只读用户不请求
  if (!current.value || !canManage(current.value)) {
    members.value = []
    joinReqs.value = []
    return
  }
  const [m, r] = await Promise.all([kbApi.members(current.value.id), kbApi.joinRequests(current.value.id)])
  members.value = m.data || []
  joinReqs.value = r.data || []
}

const joinStatus = ref<Record<number, string>>({})
async function loadJoinStatus() {
  try {
    const res = await kbApi.myJoinRequests()
    const map: Record<number, string> = {}
    for (const r of res.data || []) map[r.kbId] = r.status
    joinStatus.value = map
  } catch {
    joinStatus.value = {}
  }
}
async function applyJoin(row: any) {
  const { value } = await ElMessageBox.prompt('填写申请理由（可选）', `申请加入「${row.name}」`, {
    inputValue: '',
    confirmButtonText: '提交申请',
    cancelButtonText: '取消',
  }).catch(() => ({ value: undefined }))
  if (value === undefined) return
  await kbApi.joinKb(row.id, value)
  ElMessage.success('已提交申请，等待管理员审批')
  await loadJoinStatus()
}
async function review(row: any, approve: boolean) {
  await kbApi.reviewJoin(row.id, approve)
  ElMessage.success(approve ? '已通过' : '已拒绝')
  await loadMembers()
}

const memberVisible = ref(false)
const memberName = ref('')
const memberRole = ref('VIEWER')
function openMembers(row: any) {
  current.value = row
  memberVisible.value = true
  loadMembers()
}
async function addMember() {
  if (!current.value || !memberName.value.trim()) return
  await kbApi.addMember(current.value.id, { username: memberName.value.trim(), role: memberRole.value })
  memberName.value = ''
  await loadMembers()
}
async function removeMember(userId: number) {
  if (!current.value) return
  await kbApi.removeMember(current.value.id, userId)
  await loadMembers()
}

let pendingTimer: ReturnType<typeof setInterval> | null = null
onMounted(async () => {
  await load()
  await loadJoinStatus()
  pendingTimer = setInterval(() => {
    if (!document.hidden) loadPendingCounts()
  }, 30000)
})
</script>

<style scoped>
.page {
  min-height: 100%;
  background: var(--kb-bg);
  padding: 26px 28px 40px;
}
.wrap {
  max-width: 1180px;
  margin: 0 auto;
}
.pagehead {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
}
.pagehead h1 {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  font-size: 22px;
  font-weight: 650;
  color: var(--kb-ink);
}
.cnt {
  font-size: 12px;
  font-weight: 600;
  color: var(--kb-muted);
  background: var(--kb-panel);
  border: 1px solid var(--kb-line);
  border-radius: 7px;
  padding: 1px 7px;
}
.sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--kb-muted);
}
.stats {
  display: flex;
  gap: 10px;
  margin: 18px 0;
}
.stat {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  background: var(--kb-panel);
  border: 1px solid var(--kb-line);
  border-radius: 12px;
}
.stat .ic {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border-radius: 8px;
  background: var(--kb-hover);
  color: var(--kb-muted);
}
.stat b {
  font-size: 15px;
  color: var(--kb-ink);
  margin-right: 6px;
}
.stat span span {
  font-size: 11.5px;
  color: var(--kb-muted);
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 16px;
}
.search {
  display: flex;
  align-items: center;
  gap: 7px;
  height: 32px;
  padding: 0 10px;
  min-width: 240px;
  background: var(--kb-panel);
  border: 1px solid var(--kb-line);
  border-radius: 9px;
  color: var(--kb-faint);
}
.search input {
  border: 0;
  outline: none;
  background: transparent;
  font-size: 13px;
  color: var(--kb-ink);
  width: 100%;
}
.seg {
  display: flex;
  background: var(--kb-panel);
  border: 1px solid var(--kb-line);
  border-radius: 9px;
  overflow: hidden;
}
.seg button {
  width: 32px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  background: transparent;
  color: var(--kb-faint);
  cursor: pointer;
}
.seg button.on {
  background: var(--kb-sel);
  color: var(--kb-ink);
}
.body {
  min-height: 220px;
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 16px;
}
.card {
  position: relative;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  gap: 6px;
  height: 140px;
  padding: 14px 14px 10px 18px;
  background: var(--kb-panel);
  border: 1px solid var(--kb-line);
  border-radius: 14px;
  cursor: pointer;
  overflow: hidden;
  transition: box-shadow 0.18s ease, transform 0.18s ease;
}
.card:hover {
  box-shadow: 0 10px 28px -18px rgba(20, 22, 26, 0.35);
  transform: translateY(-1px);
}
.spine {
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 0 3px 3px 0;
}
.top {
  display: flex;
  gap: 10px;
  min-width: 0;
}
.kicon {
  width: 34px;
  height: 34px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 10px;
}
.kicon.lg {
  width: 40px;
  height: 40px;
}
.tt {
  min-width: 0;
}
.name {
  font-size: 14px;
  font-weight: 650;
  color: var(--kb-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.desc {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--kb-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.badge {
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 6px;
  border: 1px solid var(--kb-line);
  color: var(--kb-muted);
}
.badge.pub {
  color: var(--kb-ok, #177245);
  background: var(--kb-ok-soft, rgba(23, 114, 69, 0.08));
  border-color: rgba(23, 114, 69, 0.2);
}
.badge.priv {
  color: var(--kb-muted);
  background: var(--kb-hover);
}
.docs {
  margin-left: auto;
  font-size: 12px;
  color: var(--kb-muted);
}
.docs b {
  color: var(--kb-ink);
}
.foot {
  display: flex;
  align-items: center;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--kb-line);
}
.owner {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.av {
  width: 20px;
  height: 20px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 50%;
  color: var(--kb-on-accent, #fff);
  font-size: 10px;
}
.oname {
  font-size: 12px;
  color: var(--kb-ink-2);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.time {
  font-size: 12px;
  color: var(--kb-faint);
}
.acts {
  margin-left: auto;
  display: flex;
  gap: 2px;
}
.acts button {
  width: 24px;
  height: 24px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--kb-faint);
  cursor: pointer;
}
.acts button:hover {
  background: var(--kb-hover);
  color: var(--kb-ink);
}
.join {
  position: absolute;
  top: 12px;
  right: 12px;
}
.joinbtn {
  border: 0;
  background: var(--kb-accent-soft);
  color: var(--kb-accent-ink);
  font-size: 11.5px;
  padding: 3px 8px;
  border-radius: 7px;
  cursor: pointer;
}
.waiting {
  font-size: 11.5px;
  color: var(--kb-faint);
}
.empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
  padding: 60px 0;
  color: var(--kb-faint);
}
.empty p {
  margin: 0;
  font-size: 13px;
}
.pager {
  margin-top: 18px;
  justify-content: flex-end;
}
.tname {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.ticon {
  width: 24px;
  height: 24px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 7px;
}
.tlabel {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--kb-ink);
  font-weight: 500;
}
.sp {
  width: 3px;
  height: 14px;
  border-radius: 2px;
}
.member-add {
  display: flex;
  gap: 8px;
  margin-bottom: 12px;
}
.dwrap {
  display: flex;
  flex-direction: column;
  height: 100%;
}
.dhead {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-bottom: 14px;
  border-bottom: 1px solid var(--kb-line);
}
.dtt {
  min-width: 0;
  flex: 1;
}
.dname {
  font-size: 15px;
  font-weight: 650;
  color: var(--kb-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dsub {
  margin-top: 3px;
  font-size: 12px;
  color: var(--kb-muted);
}
.iconbtn {
  width: 28px;
  height: 28px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--kb-muted);
  cursor: pointer;
}
.iconbtn:hover {
  background: var(--kb-hover);
}
.dtabs {
  display: flex;
  gap: 0;
  padding: 12px 0 0;
  border-bottom: 1px solid var(--kb-line);
}
.dtabs button {
  position: relative;
  border: 0;
  background: transparent;
  padding: 6px 14px 9px;
  font-size: 13px;
  color: var(--kb-muted);
  cursor: pointer;
}
.dtabs button.on {
  color: var(--kb-ink);
  font-weight: 600;
}
.dtabs button.on::after {
  content: '';
  position: absolute;
  left: 12px;
  right: 12px;
  bottom: -1px;
  height: 2px;
  border-radius: 2px;
  background: var(--kb-accent);
}
.tcount {
  color: var(--kb-muted);
  font-weight: 400;
}
.dbody {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding-bottom: 12px;
}
.dsec {
  font-size: 11px;
  color: var(--kb-faint);
  margin: 10px 0 6px;
}
.dhint {
  font-size: 12.5px;
  color: var(--kb-faint);
  padding: 8px 0;
}
.docrow {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 0;
  border-bottom: 1px solid var(--kb-line);
}
.ft {
  flex: none;
  font-size: 10px;
  font-weight: 600;
  color: var(--kb-accent-ink);
  background: var(--kb-accent-soft);
  border-radius: 5px;
  padding: 2px 5px;
}
.dt {
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.dn {
  font-size: 13px;
  color: var(--kb-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.dm {
  font-size: 11.5px;
  color: var(--kb-faint);
}
.reqrow,
.memrow {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-bottom: 1px solid var(--kb-line);
}
.rt {
  min-width: 0;
  flex: 1;
  display: flex;
  flex-direction: column;
}
.mt {
  min-width: 0;
  flex: 1;
  display: flex;
  align-items: center;
  gap: 8px;
}
.rt b,
.mn {
  min-width: 0;
  font-size: 13px;
  color: var(--kb-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rt span,
.mr {
  flex: none;
  font-size: 11.5px;
  color: var(--kb-faint);
}
.btn {
  border: 1px solid var(--kb-line);
  background: var(--kb-panel);
  border-radius: 7px;
  padding: 4px 10px;
  font-size: 12px;
  color: var(--kb-ink-2);
  cursor: pointer;
}
.btn.sm {
  padding: 3px 8px;
  font-size: 11.5px;
}
.btn.ghost {
  background: transparent;
}
.dfoot {
  flex: none;
  display: flex;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--kb-line);
}

/* 卡片「···」菜单 */
.more-btn {
  width: 26px;
  height: 26px;
}
.acts :deep(.el-dropdown) {
  display: inline-flex;
}

/* 抽屉：文档区标题 + 上传 */
.dsecrow {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin: 14px 0 8px;
}
.dsecrow .dsec {
  margin: 0;
}
.btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.upload-split :deep(.el-button) {
  height: 28px;
  padding: 0 10px;
  gap: 4px;
  font-size: 12px;
  font-weight: 500;
  border-radius: 7px;
}
.upload-split :deep(.el-button-group .el-button:first-child) {
  border-radius: 7px 0 0 7px;
}
.upload-split :deep(.el-button-group .el-button:last-child) {
  border-radius: 0 7px 7px 0;
}

/* 创建/编辑知识库抽屉 */
.ed {
  display: flex;
  flex-direction: column;
  min-height: 100%;
}
.edhead {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
}
.edtitle {
  font-size: 16px;
  font-weight: 650;
  color: var(--kb-ink);
}
.edsub {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--kb-muted);
}
.edclose {
  width: 30px;
  height: 30px;
  display: grid;
  place-items: center;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--kb-muted);
  cursor: pointer;
}
.edclose:hover {
  background: var(--kb-hover);
  color: var(--kb-ink);
}
.pv {
  position: relative;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 14px 14px 14px 18px;
  margin-bottom: 18px;
  border: 1px solid var(--kb-line);
  border-radius: 14px;
  background: var(--kb-panel);
  overflow: hidden;
}
.pv-spine {
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 0 3px 3px 0;
}
.pv-icon {
  width: 34px;
  height: 34px;
  flex: none;
  display: grid;
  place-items: center;
  border-radius: 10px;
}
.pv-tt {
  min-width: 0;
  flex: 1;
}
.pv-name {
  font-size: 14px;
  font-weight: 650;
  color: var(--kb-ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pv-desc {
  margin-top: 3px;
  font-size: 12.5px;
  color: var(--kb-muted);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.pv-badge {
  flex: none;
  font-size: 11px;
  padding: 1px 7px;
  border-radius: 6px;
  border: 1px solid var(--kb-line);
  color: var(--kb-muted);
}
.field {
  margin-bottom: 16px;
}
.field > label {
  display: block;
  margin-bottom: 6px;
  font-size: 12.5px;
  color: var(--kb-muted);
}
.vseg {
  display: flex;
  gap: 8px;
}
.vseg button {
  flex: 1;
  height: 36px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  border: 1px solid var(--kb-line);
  border-radius: 9px;
  background: var(--kb-panel);
  color: var(--kb-muted);
  font-size: 13px;
  font-family: inherit;
  cursor: pointer;
}
.vseg button.on {
  border-color: var(--kb-accent);
  background: var(--kb-accent-soft);
  color: var(--kb-accent-ink);
}
.swatches {
  display: flex;
  gap: 9px;
  flex-wrap: wrap;
}
.swatches button {
  width: 26px;
  height: 26px;
  padding: 0;
  border: 2px solid transparent;
  border-radius: 8px;
  outline: 1px solid var(--kb-line);
  outline-offset: 1px;
  cursor: pointer;
}
.swatches button.on {
  border-color: var(--kb-panel);
  box-shadow: 0 0 0 2px var(--kb-accent);
}
.icopick {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.icopick button {
  width: 38px;
  height: 38px;
  display: grid;
  place-items: center;
  border: 1px solid var(--kb-line);
  border-radius: 9px;
  background: var(--kb-panel);
  color: var(--kb-muted);
  cursor: pointer;
}
.icopick button.on {
  border-color: var(--kb-accent);
  background: var(--kb-accent-soft);
  color: var(--kb-accent-ink);
}
.edfoot {
  margin-top: auto;
  padding-top: 16px;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

/* ── 表格视图 ── */
.kb-table {
  background: var(--kb-panel);
  border: 1px solid var(--kb-line);
  border-radius: 12px;
  overflow: hidden;
  font-size: 13px;
  --el-table-border-color: transparent;
  --el-table-header-bg-color: transparent;
  --el-table-bg-color: var(--kb-panel);
  --el-table-tr-bg-color: var(--kb-panel);
  --el-table-row-hover-bg-color: var(--kb-hover);
}
.kb-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}
.kb-table :deep(th.el-table__cell) {
  background: transparent;
  border-bottom: 1px solid var(--kb-line);
  padding: 9px 0;
  color: var(--kb-faint);
  font-size: 12px;
  font-weight: 500;
}
.kb-table :deep(td.el-table__cell) {
  padding: 11px 0;
  border-bottom: 1px solid var(--kb-line);
  color: var(--kb-ink-2);
  background: transparent;
}
.kb-table :deep(.el-table__row:last-child td.el-table__cell) {
  border-bottom: 0;
}
.kb-table :deep(.el-table__row:hover > td.el-table__cell) {
  background: var(--kb-hover);
}
.kb-table :deep(.el-checkbox__inner) {
  border-radius: 4px;
}
.kb-table :deep(.el-dropdown) {
  display: inline-flex;
  vertical-align: middle;
}
.kb-table :deep(.el-dropdown) {
  display: inline-flex;
  vertical-align: middle;
}
.tag {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 8px;
  border-radius: 6px;
  font-size: 11.5px;
  line-height: 1;
  white-space: nowrap;
}
.tag-pub {
  color: var(--kb-ok);
  background: var(--kb-ok-soft);
}
.tag-priv {
  color: var(--kb-muted);
  background: var(--kb-hover);
}
.tag-owner {
  color: var(--kb-accent-ink);
  background: var(--kb-accent-soft);
}
.tag-admin {
  color: #8b5cf6;
  background: rgba(139, 92, 246, 0.14);
}
.tag-editor {
  color: var(--kb-warn);
  background: var(--kb-warn-soft);
}
.tag-viewer,
.tag-public {
  color: var(--kb-faint);
  background: var(--kb-hover);
}
.tag-req {
  min-width: 20px;
  justify-content: center;
  padding: 0 6px;
  border-radius: 999px;
  color: var(--kb-warn);
  background: var(--kb-warn-soft);
}
.dim {
  color: var(--kb-faint);
}
.more-link {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  border: 0;
  background: transparent;
  padding: 0;
  margin-left: 10px;
  font-size: 13px;
  font-family: inherit;
  color: var(--kb-accent-ink);
  cursor: pointer;
}
.more-link .el-icon {
  width: 12px;
  height: 12px;
}
.bulkbar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 7px 12px;
  margin-bottom: 10px;
  border: 1px solid var(--kb-line);
  border-radius: 9px;
  background: var(--kb-panel);
  font-size: 12.5px;
  color: var(--kb-muted);
}
.bulkcount {
  color: var(--kb-ink);
  font-weight: 600;
}
.bulkbtn {
  margin-left: auto;
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 12.5px;
  font-family: inherit;
  color: var(--kb-accent-ink);
  cursor: pointer;
}
.bulkbtn.danger {
  margin-left: 0;
  color: var(--kb-danger);
}
.tfoot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 14px;
  font-size: 12.5px;
  color: var(--kb-faint);
}

/* 抽屉动态时间线 */
.feedrow {
  position: relative;
  display: flex;
  gap: 10px;
  padding: 0 0 18px;
}
.feedrow:last-child {
  padding-bottom: 0;
}
.feedrow:not(:last-child)::before {
  content: '';
  position: absolute;
  left: 4px;
  top: 14px;
  bottom: -5px;
  width: 1px;
  background: var(--kb-line);
}
.fdot {
  width: 9px;
  height: 9px;
  flex: none;
  margin-top: 5px;
  border-radius: 50%;
  background: var(--kb-faint);
  z-index: 1;
  box-shadow: 0 0 0 3px var(--kb-panel);
}
.f-kb_create,
.f-kb_update {
  background: var(--kb-accent);
}
.f-doc {
  background: var(--kb-ok);
}
.f-chat {
  background: var(--kb-warn);
}
.f-kb_member_add,
.f-kb_member_remove,
.f-kb_join_review {
  background: var(--kb-accent-ink);
}
.fbody {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ftitle {
  font-size: 13.5px;
  color: var(--kb-ink);
  overflow-wrap: anywhere;
}
.fdetail {
  font-size: 12px;
  color: var(--kb-muted);
  overflow-wrap: anywhere;
}
.ftime {
  font-size: 11.5px;
  color: var(--kb-faint);
}

/* 抽屉动态时间线 */
.feedrow {
  display: flex;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px solid var(--kb-line);
}
.feedrow:last-child {
  border-bottom: 0;
}
.fdot {
  width: 7px;
  height: 7px;
  flex: none;
  margin-top: 7px;
  border-radius: 50%;
  background: var(--kb-faint);
}
.f-kb_create,
.f-kb_update {
  background: var(--kb-accent);
}
.f-doc {
  background: var(--kb-ok);
}
.f-chat {
  background: var(--kb-warn);
}
.f-kb_member_add,
.f-kb_member_remove,
.f-kb_join_review {
  background: var(--kb-accent-ink);
}
.fbody {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.ftitle {
  font-size: 13px;
  color: var(--kb-ink);
  overflow-wrap: anywhere;
}
.fdetail {
  font-size: 12px;
  color: var(--kb-muted);
  overflow-wrap: anywhere;
}
.ftime {
  flex: none;
  font-size: 11.5px;
  color: var(--kb-faint);
}
</style>
