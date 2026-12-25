<template>
  <div class="login-page js-motion" :class="{ 'reduced': reduced }">
    <div class="page">
      <section class="brand">
        <div class="brand-top" data-anim>
          <div class="logo">
            <span class="mark" aria-hidden="true">
              <BookGlyph :size="20" />
            </span>
            <span class="name">智能知识库</span>
          </div>
          <span class="brand-meta">毕业设计 · 2026</span>
        </div>

        <div class="hero">
          <div class="hero-head">
            <div>
              <span class="eyebrow" data-anim><span class="dot"></span>企业级知识问答平台</span>
              <h1>
                <span class="line"><span class="line-inner">企业级智能知识库</span></span>
                <span class="line"><span class="line-inner">问答系统</span></span>
              </h1>
            </div>
            <p class="lede" data-anim>混合检索 · 引用溯源 · 权限管控，让组织知识触手可及。</p>
          </div>

          <div class="console" data-anim>
            <div class="line-zone" ref="lineZoneRef">
              <div class="line-head">
                <span class="lh-dot"></span>引用晾晒架
                <span class="line-live"><b ref="pvLiveValRef">100%</b><span ref="pvLiveTagRef">召回率</span></span>
                <span class="pv-pin">指标联动</span>
                <div class="line-dots" ref="pvDotsRef" role="tablist" aria-label="切换问答示例"></div>
                <span class="line-hint">拖卡片上架 · 拖离绳取下 · 点击翻面</span>
              </div>
              <div class="line-stage" ref="lineStageRef">
                <svg class="line-rope" aria-hidden="true"><path ref="ropePathRef"/><path ref="ropeShadeRef"/></svg>
                <div class="line-cards" ref="lineCardsRef"></div>
                <div class="line-pile" ref="linePileRef" role="button" tabindex="0" aria-label="待晾卡片堆，回车挂上最上面一张"></div>
                <div class="pile-note" ref="pileNoteRef">待晾 · 2 张</div>
              </div>
            </div>
          </div>
        </div>
      </section>

      <section class="auth">
        <div class="auth-shell">
          <div class="auth-over" data-anim>工作台入口</div>
          <div class="card" ref="cardRef" data-anim>
            <div class="card-logo">
              <span class="mark" aria-hidden="true">
                <BookGlyph :size="18" />
              </span>
              <span class="name">智能知识库</span>
            </div>

            <div class="tabs" ref="tabsRef" role="tablist" aria-label="登录或注册" :class="{ reg: mode === 'register' }">
              <span class="tab-glide" aria-hidden="true"></span>
              <button type="button" role="tab" :aria-selected="mode === 'login'" @click="switchMode('login')">登录</button>
              <button type="button" role="tab" :aria-selected="mode === 'register'" @click="switchMode('register')">注册</button>
            </div>

            <div class="head">
              <h2>{{ mode === 'login' ? '欢迎回来' : '创建账号' }}</h2>
              <p>{{ mode === 'login' ? '请输入账号信息进入工作台' : '填写信息注册新账号' }}</p>
            </div>

            <form v-show="mode === 'login'" ref="loginFormEl" novalidate @submit.prevent="handleLogin">
              <div class="field" :class="{ invalid: !!loginErr.user, shake: shakeKey > 0 }" :key="'lu' + shakeKey">
                <label for="loginUser">用户名</label>
                <div class="control">
                  <span class="lead" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8" r="3.4"/><path d="M5.5 20a6.5 6.5 0 0 1 13 0"/></svg>
                  </span>
                  <input id="loginUser" ref="loginUserRef" v-model="loginForm.username" type="text" autocomplete="username" placeholder="请输入用户名" @input="loginErr.user = ''">
                </div>
                <span class="err">{{ loginErr.user }}</span>
              </div>
              <div class="field" :class="{ invalid: !!loginErr.pass }">
                <label for="loginPass">密码</label>
                <div class="control has-toggle">
                  <span class="lead" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="5" y="10.5" width="14" height="9" rx="2"/><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5"/></svg>
                  </span>
                  <input id="loginPass" v-model="loginForm.password" :type="showPwd ? 'text' : 'password'" autocomplete="current-password" placeholder="请输入密码" @input="loginErr.pass = ''">
                  <button type="button" class="eye" :aria-label="showPwd ? '隐藏密码' : '显示密码'" :aria-pressed="showPwd" @click="showPwd = !showPwd">
                    <svg v-if="showPwd" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 3l18 18"/><path d="M10.6 6.1A9.7 9.7 0 0 1 12 6c6 0 9.5 6 9.5 6a15.8 15.8 0 0 1-3.3 3.9"/><path d="M6.2 7.8A15.6 15.6 0 0 0 2.5 12S6 18 12 18a9.4 9.4 0 0 0 3.4-.6"/><path d="M9.9 9.9a3 3 0 0 0 4.2 4.2"/></svg>
                    <svg v-else width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="3"/></svg>
                  </button>
                </div>
                <span class="caps" :class="{ on: capsOn.loginPass }">大写锁定已开启</span>
                <span class="err">{{ loginErr.pass }}</span>
              </div>
              <label class="remember">
                <input type="checkbox" v-model="rememberMe">记住用户名
              </label>
              <button type="submit" class="submit" :class="{ loading }" :disabled="loading">
                <span class="spin" aria-hidden="true"></span>
                <span class="label">{{ loading ? '处理中' : '登录' }}</span>
              </button>
            </form>

            <form v-show="mode === 'register'" ref="regFormEl" novalidate @submit.prevent="handleRegister">
              <div class="field" :class="{ invalid: !!regErr.realName }">
                <label for="regReal">姓名</label>
                <div class="control">
                  <span class="lead" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M20 21v-2a4 4 0 0 0-4-4H8a4 4 0 0 0-4 4v2"/><circle cx="12" cy="7" r="4"/></svg>
                  </span>
                  <input id="regReal" v-model="regForm.realName" type="text" placeholder="选填" @input="regErr.realName = ''">
                </div>
                <span class="err">{{ regErr.realName }}</span>
              </div>
              <div class="field" :class="{ invalid: !!regErr.user }">
                <label for="regUser">用户名</label>
                <div class="control">
                  <span class="lead" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><circle cx="12" cy="8" r="3.4"/><path d="M5.5 20a6.5 6.5 0 0 1 13 0"/></svg>
                  </span>
                  <input id="regUser" v-model="regForm.username" type="text" autocomplete="username" placeholder="设置用户名（3-32 位）" @input="regErr.user = ''">
                </div>
                <span class="err">{{ regErr.user }}</span>
              </div>
              <div class="field" :class="{ invalid: !!regErr.pass }">
                <label for="regPass">密码</label>
                <div class="control has-toggle">
                  <span class="lead" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="5" y="10.5" width="14" height="9" rx="2"/><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5"/></svg>
                  </span>
                  <input id="regPass" v-model="regForm.password" :type="showPwd ? 'text' : 'password'" autocomplete="new-password" placeholder="设置密码（8-64 位，含字母和数字）" @input="regErr.pass = ''">
                  <button type="button" class="eye" :aria-label="showPwd ? '隐藏密码' : '显示密码'" :aria-pressed="showPwd" @click="showPwd = !showPwd">
                    <svg v-if="showPwd" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M3 3l18 18"/><path d="M10.6 6.1A9.7 9.7 0 0 1 12 6c6 0 9.5 6 9.5 6a15.8 15.8 0 0 1-3.3 3.9"/><path d="M6.2 7.8A15.6 15.6 0 0 0 2.5 12S6 18 12 18a9.4 9.4 0 0 0 3.4-.6"/><path d="M9.9 9.9a3 3 0 0 0 4.2 4.2"/></svg>
                    <svg v-else width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"/><circle cx="12" cy="12" r="3"/></svg>
                  </button>
                </div>
                <div class="meter" :data-level="pwLevel" aria-hidden="true"><i></i><i></i><i></i></div>
                <span class="meter-note">强度：{{ pwNote }}</span>
                <span class="caps" :class="{ on: capsOn.regPass }">大写锁定已开启</span>
                <span class="err">{{ regErr.pass }}</span>
              </div>
              <div class="field" :class="{ invalid: !!regErr.confirm }">
                <label for="regConfirm">确认密码</label>
                <div class="control has-toggle">
                  <span class="lead" aria-hidden="true">
                    <svg width="17" height="17" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><rect x="5" y="10.5" width="14" height="9" rx="2"/><path d="M8 10.5V8a4 4 0 0 1 8 0v2.5"/></svg>
                  </span>
                  <input id="regConfirm" v-model="regForm.confirm" type="password" autocomplete="new-password" placeholder="再次输入密码" @input="regErr.confirm = ''">
                </div>
                <span class="match" :class="{ on: !!regForm.confirm && regForm.confirm === regForm.password }">两次输入一致</span>
                <span class="caps" :class="{ on: capsOn.regConfirm }">大写锁定已开启</span>
                <span class="err">{{ regErr.confirm }}</span>
              </div>
              <button type="submit" class="submit" :class="{ loading }" :disabled="loading">
                <span class="spin" aria-hidden="true"></span>
                <span class="label">{{ loading ? '处理中' : '注册' }}</span>
              </button>
            </form>

            <p class="terms">{{ mode === 'login' ? '登录' : '注册' }}即代表同意 <a href="#" @click.prevent>服务条款</a> 与 <a href="#" @click.prevent>隐私政策</a></p>
          </div>
        </div>
      </section>
    </div>

    <footer>
      <span>© 2026 智能知识库问答系统</span>
      <span>毕业设计 · 毕业论文配套系统</span>
    </footer>

    <div class="toast" :class="{ show: toastOn, ok: toastOk }" role="status" aria-live="polite">
      <span class="tdot"></span><span>{{ toastText }}</span>
    </div>

    <div class="curtain slab" ref="slabRef" aria-hidden="true"></div>
    <div class="curtain" ref="curtainRef" aria-hidden="true">
      <div class="curtain-inner">
        <div class="curtain-mark">
          <span class="cm-box">
            <BookGlyph :size="20" />
          </span>智能知识库
        </div>
        <div class="curtain-bar"><i></i></div>
      </div>
      <span class="curtain-edge"></span>
    </div>

    <canvas id="fxCanvas" aria-hidden="true" ref="fxCanvasRef"></canvas>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import BookGlyph from '@/components/BookGlyph.vue'
import gsap from 'gsap'
import { ScrollTrigger } from 'gsap/ScrollTrigger'

gsap.registerPlugin(ScrollTrigger)

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches
const lineZoneRef = ref<HTMLElement>()

const mode = ref<'login' | 'register'>('login')
const loading = ref(false)
const showPwd = ref(false)
const rememberMe = ref(false)
const loginForm = reactive({ username: '', password: '' })
const regForm = reactive({ username: '', password: '', confirm: '', realName: '' })
const loginErr = reactive({ user: '', pass: '' })
const regErr = reactive({ user: '', pass: '', confirm: '', realName: '' })
const capsOn = reactive({ loginPass: false, regPass: false, regConfirm: false })
const shakeKey = ref(0)
const pwLevel = ref(0)
const toastOn = ref(false)
const toastOk = ref(false)
const toastText = ref('')

const cardRef = ref<HTMLElement>()
const loginFormEl = ref<HTMLFormElement>()
const regFormEl = ref<HTMLFormElement>()
const tabsRef = ref<HTMLElement>()
const curtainRef = ref<HTMLElement>()
const slabRef = ref<HTMLElement>()
const fxCanvasRef = ref<HTMLCanvasElement>()
const lineStageRef = ref<HTMLElement>()
const lineCardsRef = ref<HTMLElement>()
const linePileRef = ref<HTMLElement>()
const pileNoteRef = ref<HTMLElement>()
const ropePathRef = ref<SVGPathElement>()
const ropeShadeRef = ref<SVGPathElement>()
const pvDotsRef = ref<HTMLElement>()
const pvLiveValRef = ref<HTMLElement>()
const pvLiveTagRef = ref<HTMLElement>()

let toastTimer: ReturnType<typeof setTimeout> | null = null
function toast(msg: string, ok = false) {
  toastText.value = msg
  toastOk.value = ok
  toastOn.value = true
  if (toastTimer) clearTimeout(toastTimer)
  toastTimer = setTimeout(() => (toastOn.value = false), 2600)
}

function switchMode(target: 'login' | 'register') {
  if (mode.value === target) return
  void morphCard(
    () => {
      mode.value = target
      loginErr.user = loginErr.pass = ''
      regErr.user = regErr.pass = regErr.confirm = ''
    },
    () => {
      if (reduced) return
      const form = target === 'login' ? loginFormEl.value : regFormEl.value
      if (!form) return
      // 表单字段轻量错峰入场；overwrite 防止与开场时间线抢同一批元素
      gsap.fromTo(
        form.querySelectorAll<HTMLElement>('.field, .remember, .submit, .terms'),
        { y: 10, opacity: 0 },
        { y: 0, opacity: 1, duration: 0.4, ease: 'power3.out', stagger: 0.04, overwrite: true, clearProps: 'opacity,transform' }
      )
    }
  )
}
async function morphCard(mutate: () => void, after?: () => void) {
  const card = cardRef.value
  if (!card || reduced) {
    mutate()
    after?.()
    return
  }
  const h0 = card.getBoundingClientRect().height
  mutate()
  // v-show 的 DOM 更新是异步的，必须等下一帧再量目标高度，否则量到旧值导致高度过渡失效
  await nextTick()
  const h1 = card.getBoundingClientRect().height
  after?.()
  if (Math.abs(h1 - h0) < 2) return
  card.style.height = h0 + 'px'
  card.style.overflow = 'hidden'
  // 强制同步布局，把起始高度锚定进样式计算，否则同帧内改到 h1 会被合并成硬切
  void card.offsetHeight
  requestAnimationFrame(() => {
    card.style.transition = 'height .55s var(--ease)'
    card.style.height = h1 + 'px'
    const end = (e: TransitionEvent) => {
      // tab 滑块的 transitionend 会冒泡上来，只认卡片自身的高度过渡结束
      if (e.target !== card || e.propertyName !== 'height') return
      card.style.transition = ''
      card.style.height = ''
      card.style.overflow = ''
      card.removeEventListener('transitionend', end)
    }
    card.addEventListener('transitionend', end)
  })
}

function strength(v: string) {
  let n = 0
  if (v.length >= 8) n++
  if (v.length >= 12) n++
  if (/[a-z]/.test(v) && /[A-Z]/.test(v)) n++
  if (/\d/.test(v)) n++
  if (/[^A-Za-z0-9]/.test(v)) n++
  return v ? Math.max(1, Math.min(3, Math.ceil((n * 3) / 5))) : 0
}
const pwNote = ref('待输入')
watch(
  () => regForm.password,
  (v) => {
    pwLevel.value = strength(v)
    pwNote.value = pwLevel.value === 0 ? '待输入' : pwLevel.value === 1 ? '弱' : pwLevel.value === 2 ? '中' : '强'
  }
)

async function handleLogin() {
  loginErr.user = loginForm.username.trim() ? '' : '请输入用户名'
  loginErr.pass = loginForm.password ? '' : '请输入密码'
  if (loginErr.user || loginErr.pass) {
    shakeKey.value++
    ;(loginErr.user ? (document.getElementById('loginUser') as HTMLInputElement) : (document.getElementById('loginPass') as HTMLInputElement))?.focus()
    return
  }
  loading.value = true
  try {
    await userStore.login(loginForm.username.trim(), loginForm.password)
    try {
      if (rememberMe.value) localStorage.setItem('kb-user', loginForm.username.trim())
      else localStorage.removeItem('kb-user')
    } catch {}
    toast('登录成功，正在进入工作台…', true)
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } catch {
    shakeKey.value++
  } finally {
    loading.value = false
  }
}

async function handleRegister() {
  regErr.user = regForm.username.trim() ? '' : '请输入用户名'
  if (!regErr.user && (regForm.username.trim().length < 3 || regForm.username.trim().length > 32)) regErr.user = '用户名长度需 3-32 位'
  regErr.pass = regForm.password ? '' : '请输入密码'
  if (!regErr.pass && regForm.password.length < 8) regErr.pass = '密码长度需 8-64 位'
  if (!regErr.pass && !/^(?=.*[A-Za-z])(?=.*\d).+$/.test(regForm.password)) regErr.pass = '密码需包含字母和数字'
  regErr.confirm = regForm.confirm && regForm.confirm === regForm.password ? '' : '两次输入的密码不一致'
  const firstBad = (['user', 'pass', 'confirm'] as const).find((k) => regErr[k])
  if (firstBad) {
    const map: Record<string, string> = { user: 'regUser', pass: 'regPass', confirm: 'regConfirm' }
    ;(document.getElementById(map[firstBad]) as HTMLInputElement)?.focus()
    return
  }
  loading.value = true
  try {
    await userStore.register(regForm.username.trim(), regForm.password, regForm.realName)
    ElMessage.success('注册成功，已自动登录')
    const redirect = (route.query.redirect as string) || '/dashboard'
    router.replace(redirect)
  } catch {
    // message already shown by interceptor
  } finally {
    loading.value = false
  }
}

try {
  const saved = localStorage.getItem('kb-user')
  if (saved) {
    loginForm.username = saved
    rememberMe.value = true
  }
} catch {}

function capsUpdate(field: 'loginPass' | 'regPass' | 'regConfirm', e: KeyboardEvent) {
  capsOn[field] = !!e.getModifierState && e.getModifierState('CapsLock')
}
function capsClear(field: 'loginPass' | 'regPass' | 'regConfirm') {
  capsOn[field] = false
}

/* ═══ 登录页固定浅色：摘掉深色类，离开时恢复 ═══ */
const hadDark = document.documentElement.classList.contains('dark')
onMounted(() => {
  document.documentElement.classList.remove('dark')
  document.documentElement.dataset.theme = 'light'
})
onBeforeUnmount(() => {
  if (hadDark) {
    document.documentElement.classList.add('dark')
    document.documentElement.dataset.theme = 'dark'
  }
})

/* ═══ 晾晒架 + 特效 + 开场（移植自 login-redesign.html） ═══ */
const cleanups: (() => void)[] = []
let introTl: gsap.core.Timeline | null = null
let fx: any = null
let poseCtl: any = null
let lineAPI: any = null
let liveTween: any = null
let pvTimer: ReturnType<typeof setInterval> | null = null

const METRICS = [
  { tag: '召回率', live: '召回率', html: '<div class="fmetric"><i></i><b>100%</b><span>KNN + BM25 RRF 混合检索召回率</span></div>' },
  { tag: '引用溯源', live: '可定位', html: '<div class="fmetric txt"><i></i><b>引用溯源</b><span>每条回答可定位到原文分块</span></div>' },
  { tag: '权限', live: '越权断言', html: '<div class="fmetric"><i></i><b>82 项</b><span>六角色权限矩阵越权断言全过</span></div>' }
]
const PV = [
  { q: '退款流程是怎样的？', a: '退款分三步：提交申请 → 审核 → 原路退回，全程可追踪。', c: '引用 · 产品手册 · 第4章 售后服务' },
  { q: '如何把新文档加入知识库？', a: '上传后自动分块并建立向量与全文索引，审核通过即可被检索。', c: '引用 · 技术文档 · 第2章 文档入库' },
  { q: '不同角色能看到哪些库？', a: '按六角色权限矩阵隔离，越权请求一律拒绝并留痕。', c: '引用 · 产品手册 · 第6章 权限管控' },
  { q: '回答的依据从哪里来？', a: '每条回答附带引用，可一键定位到原文分块核对。', c: '引用 · 客服问答 · 溯源说明' }
]
const PV_PAGE = [1, 0, 2, 1]

let pvFocus = -1
let pvHoverItem = -1
let pvDrag = false
const pvPinned = () => pvDrag || pvFocus >= 0 || pvHoverItem >= 0
let pvIndex = 0
let pvHover = false

function setLive(page: number) {
  const el = pvLiveValRef.value
  const tag = pvLiveTagRef.value
  if (!el || !tag || page < 0) return
  const b = METRICS[page].html.match(/<b>([^<]*)<\/b>/)?.[1] ?? ''
  tag.textContent = METRICS[page].live
  const num = parseInt(b, 10)
  if (!Number.isFinite(num)) {
    liveTween?.kill()
    el.textContent = b
    return
  }
  const suffix = b.slice(String(num).length)
  if (reduced) {
    el.textContent = b
    return
  }
  const st = { n: 0 }
  liveTween?.kill()
  liveTween = gsap.to(st, {
    n: num,
    duration: 0.9,
    ease: 'expo.out',
    onUpdate: () => (el.textContent = Math.round(st.n) + suffix),
  })
}

function paintDots() {
  const dots = pvDotsRef.value
  if (!dots) return
  Array.from(dots.children).forEach((b, i) => {
    ;(b as HTMLElement).classList.toggle('on', i === pvIndex)
    ;(b as HTMLElement).setAttribute('aria-selected', String(i === pvIndex))
  })
}
function apply(i: number) {
  paintDots()
  setLive(PV_PAGE[i])
  lineAPI?.setActive(i)
}
function go(i: number, manual: boolean, src?: string) {
  pvIndex = (i + PV.length) % PV.length
  apply(pvIndex)
  if (src !== 'hover') lineAPI?.ensure(pvIndex)
  if (manual) restart()
}
function restart() {
  if (pvTimer) clearInterval(pvTimer)
  pvTimer = null
  if (!reduced && !pvHover && !pvPinned() && !document.hidden) {
    pvTimer = setInterval(() => go(pvIndex + 1, false), 5200)
  }
}
function syncPin() {
  lineZoneRef.value?.classList.toggle('pinned', pvPinned())
  restart()
}

onMounted(() => {
  /* ── 特效画布 ── */
  const canvas = fxCanvasRef.value!
  const ctx = canvas.getContext('2d')!
  let cw = 0
  let ch = 0
  const sizeCanvas = () => {
    const dpr = Math.min(1.75, devicePixelRatio || 1)
    cw = innerWidth
    ch = innerHeight
    canvas.width = Math.round(cw * dpr)
    canvas.height = Math.round(ch * dpr)
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0)
  }
  sizeCanvas()
  window.addEventListener('resize', sizeCanvas)
  cleanups.push(() => window.removeEventListener('resize', sizeCanvas))

  const glow = document.createElement('canvas')
  glow.width = glow.height = 32
  {
    const g = glow.getContext('2d')!
    const gr = g.createRadialGradient(16, 16, 0, 16, 16, 16)
    gr.addColorStop(0, 'rgba(255,255,255,0.95)')
    gr.addColorStop(0.35, 'rgba(122,178,232,0.6)')
    gr.addColorStop(1, 'rgba(122,178,232,0)')
    g.fillStyle = gr
    g.fillRect(0, 0, 32, 32)
  }
  const INKS = ['#2b6cb0', '#7ab2e8', '#a8cdf0', '#ffffff', '#c99b6a']
  const P: any[] = []
  const R: any[] = []
  let pRaf = 0
  let pLast = 0
  const rnd = (a: number, b: number) => a + Math.random() * (b - a)
  const push = (p: any) => {
    P.push(p)
    if (P.length > 240) P.splice(0, P.length - 240)
  }
  const confetti = (x: number, y: number, vx: number, vy: number) =>
    push({ k: 0, x, y, vx, vy, t: 0, life: rnd(0.8, 1.4), w: rnd(4, 8), h: rnd(3, 5), rot: rnd(0, 6.28), vr: rnd(-9, 9), ph: rnd(0, 6.28), c: INKS[(Math.random() * INKS.length) | 0] })
  const spark = (x: number, y: number, vx: number, vy: number) => push({ k: 1, x, y, vx, vy, t: 0, life: rnd(0.45, 0.9), s: rnd(6, 14) })
  const dust = (x: number, y: number) => push({ k: 2, x, y, vx: rnd(-14, 14), vy: rnd(-34, -10), t: 0, life: rnd(1.4, 2.2), s: rnd(1.5, 3) })
  const ring = (x: number, y: number, big: boolean) => R.push({ x, y, r: big ? 10 : 6, vr: big ? 480 : 280, t: 0, life: big ? 0.7 : 0.5, w: big ? 3 : 2 })
  const step = (now: number) => {
    pRaf = 0
    const dt = pLast ? Math.min(0.05, (now - pLast) / 1000) : 0.016
    pLast = now
    ctx.clearRect(0, 0, cw, ch)
    for (let i = P.length - 1; i >= 0; i--) {
      const p = P[i]
      p.t += dt
      if (p.t >= p.life) {
        P.splice(i, 1)
        continue
      }
      const a = 1 - p.t / p.life
      if (p.k === 0) {
        p.vy += 430 * dt
        p.vx *= 0.995
        p.vy *= 0.995
        p.x += p.vx * dt
        p.y += p.vy * dt
        p.rot += p.vr * dt
        p.ph += 10 * dt
        ctx.save()
        ctx.translate(p.x, p.y)
        ctx.rotate(p.rot)
        ctx.scale(Math.cos(p.ph) || 0.05, 1)
        ctx.globalAlpha = a
        ctx.fillStyle = p.c
        ctx.fillRect(-p.w / 2, -p.h / 2, p.w, p.h)
        ctx.restore()
      } else if (p.k === 1) {
        p.vx *= 0.92
        p.vy = p.vy * 0.92 + 60 * dt
        p.x += p.vx * dt
        p.y += p.vy * dt
        ctx.globalAlpha = a * 0.9
        ctx.drawImage(glow, p.x - p.s / 2, p.y - p.s / 2, p.s, p.s)
      } else {
        p.x += p.vx * dt
        p.y += p.vy * dt
        ctx.globalAlpha = a * 0.4
        ctx.fillStyle = '#2b6cb0'
        ctx.beginPath()
        ctx.arc(p.x, p.y, p.s, 0, 6.283)
        ctx.fill()
      }
    }
    for (let i = R.length - 1; i >= 0; i--) {
      const r = R[i]
      r.t += dt
      if (r.t >= r.life) {
        R.splice(i, 1)
        continue
      }
      r.r += r.vr * dt
      ctx.globalAlpha = (1 - r.t / r.life) * 0.5
      ctx.strokeStyle = '#2b6cb0'
      ctx.lineWidth = r.w
      ctx.beginPath()
      ctx.arc(r.x, r.y, r.r, 0, 6.283)
      ctx.stroke()
    }
    ctx.globalAlpha = 1
    if (P.length || R.length) pRaf = requestAnimationFrame(step)
    else {
      pLast = 0
      ctx.clearRect(0, 0, cw, ch)
    }
  }
  const wakeP = () => {
    if (!pRaf) pRaf = requestAnimationFrame(step)
  }
  const burst = (x: number, y: number, kind: string) => {
    if (kind === 'land') {
      for (let i = 0; i < 12; i++) confetti(x, y, rnd(-240, 240), rnd(-300, -40))
      for (let i = 0; i < 8; i++) spark(x, y, rnd(-280, 280), rnd(-240, 120))
      ring(x, y, true)
    } else if (kind === 'focus') {
      for (let i = 0; i < 10; i++) spark(x, y, rnd(-240, 240), rnd(-240, 160))
      for (let i = 0; i < 6; i++) confetti(x, y, rnd(-180, 180), rnd(-240, -20))
      ring(x, y, false)
    }
    for (let i = 0; i < 3; i++) dust(x + rnd(-50, 50), y + rnd(-24, 24))
    wakeP()
  }
  let dragging = false
  let focusLock = false
  fx = {
    locked: () => dragging || focusLock,
    burst,
    locate() {
      focusLock = true
      poseCtl.set(-10, -4, 3, -6)
      const card = lineCardsRef.value?.querySelector('.hang-card.is-active') || lineCardsRef.value?.querySelector('.hang-card')
      if (card) {
        const r = (card as HTMLElement).getBoundingClientRect()
        burst(r.left + r.width / 2, r.top + 10, 'focus')
        const chip = (card as HTMLElement).querySelector('.hang-cite')
        if (chip) {
          chip.classList.remove('link')
          void (chip as HTMLElement).offsetWidth
          chip.classList.add('link')
        }
      }
    },
    release() {
      focusLock = false
      if (!dragging) poseCtl.set(0, 0, 0, 0)
    },
    dragStart() {
      dragging = true
    },
    dragEnd() {
      dragging = false
      poseCtl.set(focusLock ? -10 : 0, focusLock ? -4 : 0, focusLock ? 3 : 0, focusLock ? -6 : 0)
    },
    dust(x: number, y: number) {
      for (let i = 0; i < 8; i++) dust(x + rnd(-24, 24), y + rnd(-16, 16))
      wakeP()
    },
  }

  /* ── 晾晒架 ── */
  const stage = lineStageRef.value!
  const cardsBox = lineCardsRef.value!
  const pileHit = linePileRef.value!
  const pileNote = pileNoteRef.value!
  const rope = ropePathRef.value!
  const shade = ropeShadeRef.value!
  const lineZone = lineZoneRef.value!
  const pvDots = pvDotsRef.value!
  const TAU = Math.PI * 2
  const STEP = 1 / 240
  const SLOTS = [0.17, 0.39, 0.61, 0.83]
  const slots = () => (W < 480 ? [0.22, 0.5, 0.78] : SLOTS)
  const baseScale = () => (W < 480 ? 0.78 : 1)
  const half = () => 75 * baseScale()
  const spring = (v: number) => ({ value: v, velocity: 0 })
  const integrate = (sp: any, target: number, omega: number, zeta: number, dt: number) => {
    let left = dt
    while (left > 0) {
      const h = Math.min(STEP, left)
      left -= h
      const acc = omega * omega * (target - sp.value) - 2 * zeta * omega * sp.velocity
      sp.velocity += acc * h
      sp.value += sp.velocity * h
    }
    return Math.abs(target - sp.value) > 0.02 || Math.abs(sp.velocity) > 0.02
  }
  const snap = (sp: any, v: number) => {
    sp.value = v
    sp.velocity = 0
  }
  const cards: any[] = PV.map((p, i) => ({
    pv: i,
    slot: -1,
    el: null as HTMLElement | null,
    x: spring(0),
    y: spring(0),
    a: spring(0),
    s: spring(0.92),
    drag: false,
    moved: 0,
    samples: [] as any[],
    gx: 0,
    gy: 0,
    px: 0,
    py: 0,
    flipped: false,
    active: false,
    born: i,
    birth: 0,
    op: 1 as number | null,
    tilt: 0,
    svx: 0,
    svy: 0,
  }))
  let W = 0
  let H = 0
  let raf = 0
  let last = 0
  let idle = 0
  let seq = 4
  const sag = spring(20)
  const PIN =
    '<svg class="hang-pin" viewBox="0 0 14 26" aria-hidden="true"><path d="M4 1h6l1 9-2 12H5L3 10z" fill="#c99b6a" stroke="#a87b4f" stroke-width="1"/><path d="M3 10h8" stroke="#a87b4f" stroke-width="1.4"/><circle cx="7" cy="10" r="1.6" fill="#8a6238"/></svg>'
  const hung = () => cards.filter((c) => c.slot >= 0)
  const piled = () => cards.filter((c) => c.slot < 0)
  const measure = () => {
    W = stage.clientWidth
    H = stage.clientHeight
  }
  const ropeY = (x: number) => {
    const t = Math.max(0, Math.min(1, x / Math.max(1, W)))
    return 30 + Math.sin(Math.PI * t) * sag.value
  }
  const slotX = (i: number) => Math.max(half() + 6, Math.min(W - half() - 6, W * slots()[i]))
  const pileAnchor = () => [W - 100 * baseScale() - 18, H - 96]
  const pilePos = (idx: number) => {
    const [ax, ay] = pileAnchor()
    return [ax + (idx % 3) * 7 - 7, ay + (idx % 3) * 5 - 5, (idx % 3) * 4 - 4]
  }
  const drawRope = () => {
    const y0 = 30
    const ym = 30 + sag.value
    const d = `M 6 ${y0} Q ${W / 2} ${ym * 2 - y0} ${W - 6} ${y0}`
    rope.setAttribute('d', d)
    shade.setAttribute('d', d)
  }
  const makeCard = (c: any) => {
    const el = document.createElement('article')
    el.className = 'hang-card'
    el.setAttribute('data-pv', String(c.pv))
    el.setAttribute('role', 'button')
    el.tabIndex = 0
    el.setAttribute('aria-label', PV[c.pv].q)
    const m = METRICS[PV_PAGE[c.pv]]
    el.innerHTML =
      '<div class="hang-inner">' +
      '<div class="hang-face">' +
      PIN +
      '<div class="hang-q">' +
      PV[c.pv].q +
      '</div>' +
      '<div class="hang-a">' +
      PV[c.pv].a +
      '</div>' +
      '<div class="hang-cite" role="button" tabindex="0">' +
      PV[c.pv].c +
      '</div>' +
      '<div class="hang-tag"><span>' +
      m.live +
      '</span><span>·</span><span>' +
      (m.html.match(/<b>([^<]*)<\/b>/)?.[1] ?? '') +
      '</span></div>' +
      '</div>' +
      '<div class="hang-face hang-back">' +
      PIN +
      '<b>' +
      (m.html.match(/<b>([^<]*)<\/b>/)?.[1] ?? '') +
      '</b>' +
      '<span>' +
      (m.html.match(/<span>([^<]*)<\/span>/)?.[1] ?? '') +
      '</span>' +
      '<i>再次点击翻回问答</i>' +
      '</div></div>'
    cardsBox.appendChild(el)
    c.el = el
  }
  cards.forEach(makeCard)
  const targetOf = (c: any, t: number) => {
    if (c.drag) return [c.px - c.gx + (c.svx || 0) * 0.035, c.py - c.gy + (c.svy || 0) * 0.035, c.tilt || 0, 1.05 * baseScale()]
    if (c.slot >= 0) {
      const x = slotX(c.slot)
      const breeze = idle < 5 ? Math.sin(t * 0.9 + c.slot * 1.7) * 0.7 + Math.sin(t * 0.53 + c.slot * 2.3) * 0.4 : 0
      return [x, ropeY(x) - 4, breeze, (c.active ? 1.03 : 1) * baseScale()]
    }
    const idx = piled().indexOf(c)
    const [x, y, a] = pilePos(idx)
    return [x, y, a, 0.92 * baseScale()]
  }
  const render = (c: any) => {
    const el = c.el!
    el.style.transform = `translate3d(${c.x.value - half()}px, ${c.y.value}px, 0) rotate(${c.a.value}deg) scale(${c.s.value})`
    el.style.opacity = c.op == null ? '' : String(c.op)
    el.style.zIndex = String(c.drag ? 40 : c.slot >= 0 ? (c.active ? 24 : 12 + c.slot) : 4 + piled().indexOf(c))
    el.classList.toggle('is-active', c.active && c.slot >= 0)
    el.classList.toggle('flipped', c.flipped)
    el.classList.toggle('in-pile', c.slot < 0)
    el.classList.toggle('drag', c.drag)
  }
  const updatePile = () => {
    const n = piled().length
    pileNote.textContent = n ? '待晾 · ' + n + ' 张' : '全部已上架'
    pileHit.style.opacity = n ? '1' : '0'
    pileHit.style.pointerEvents = n ? 'auto' : 'none'
    const [ax, ay] = pileAnchor()
    pileHit.style.transform = `translate3d(${ax - half()}px, ${ay - 10}px, 0) scale(${baseScale()})`
  }
  function frame(ms: number) {
    raf = 0
    const t = ms / 1000
    const dt = last ? Math.min(0.033, t - last) : 1 / 60
    last = t
    let busy = false
    busy = integrate(sag, 16 + hung().length * 7, TAU * 1.1, 1, dt) || busy
    cards.forEach((c) => {
      const [tx, ty, ta, ts] = targetOf(c, t)
      const age = t - c.birth
      if (age < 0) {
        c.op = 0
        snap(c.x, tx)
        snap(c.y, ty + 120)
        snap(c.a, -13)
        snap(c.s, ts * 0.78)
        render(c)
        busy = true
        return
      }
      const intro = age < 2.4
      c.op = intro ? Math.min(1, age * 1.7) : 1
      const omega = c.drag ? TAU * 9 : intro ? TAU * 0.7 : TAU * 0.95
      busy = integrate(c.x, tx, omega, 1, dt) || busy
      busy = integrate(c.y, ty, omega, 1, dt) || busy
      busy = integrate(c.a, ta, c.drag ? TAU * 3 : TAU * 0.85, 1, dt) || busy
      busy = integrate(c.s, ts, intro ? TAU * 0.9 : TAU * 2.6, 1, dt) || busy
      if (intro) busy = true
      render(c)
    })
    drawRope()
    const structural = cards.some((c) => c.drag)
    if (structural) idle = 0
    else idle += dt
    if (!busy && idle >= 5) {
      last = 0
      return
    }
    raf = requestAnimationFrame(frame)
  }
  const wake = () => {
    if (!raf && !reduced) {
      idle = 0
      raf = requestAnimationFrame(frame)
    }
  }
  const staticRender = () => {
    sag.value = 16 + hung().length * 7
    sag.velocity = 0
    cards.forEach((c) => {
      const [tx, ty, ta, ts] = targetOf(c, 0)
      snap(c.x, tx)
      snap(c.y, ty)
      snap(c.a, ta)
      snap(c.s, ts)
      c.op = 1
      render(c)
    })
    drawRope()
    updatePile()
  }
  const refresh = () => {
    updatePile()
    if (reduced) staticRender()
    else wake()
  }
  const replay = (base = 0) => {
    const now = performance.now() / 1000
    cards.forEach((c, i) => {
      c.birth = now + base + i * 0.17
    })
    wake()
  }
  const freeSlot = () => {
    for (let i = 0; i < slots().length; i++) if (!cards.some((c) => c.slot === i)) return i
    return -1
  }
  const hang = (c: any, slot: number) => {
    c.slot = slot
    c.flipped = false
    c.born = seq++
    refresh()
  }
  const setActive = (pv: number) => {
    cards.forEach((c) => {
      c.active = c.pv === pv
    })
    refresh()
  }
  const ensure = (pv: number) => {
    const c = cards[pv]
    if (c.slot >= 0) {
      c.a.velocity += 40
      setActive(pv)
      refresh()
      return
    }
    let slot = freeSlot()
    if (slot < 0) {
      const oldest = hung()
        .filter((x) => x.pv !== pv)
        .sort((a, b) => a.born - b.born)[0]
      if (oldest) oldest.slot = -1
      slot = freeSlot()
      if (slot < 0) slot = 0
    }
    hang(c, slot)
    setActive(pv)
  }
  const overLine = (x: number, y: number) => {
    const r = stage.getBoundingClientRect()
    if (x < r.left || x > r.right) return false
    return Math.abs(y - (r.top + ropeY(x - r.left))) < 78
  }
  const velocityOf = (samples: any[]) => {
    if (samples.length < 2) return [0, 0]
    const a = samples[0]
    const b = samples[samples.length - 1]
    const span = Math.max(0.016, (b[0] - a[0]) / 1000)
    return [(b[1] - a[1]) / span, (b[2] - a[2]) / span]
  }
  const startDrag = (c: any, e: PointerEvent) => {
    c.drag = true
    c.moved = 0
    c.samples = [[performance.now(), e.clientX, e.clientY]]
    const r = stage.getBoundingClientRect()
    c.px = e.clientX - r.left
    c.py = e.clientY - r.top
    c.gx = c.px - c.x.value
    c.gy = c.py - c.y.value
    c.tilt = 0
    c.svx = 0
    c.svy = 0
    pvDrag = true
    fx?.dragStart()
    syncPin()
    try {
      c.el!.setPointerCapture(e.pointerId)
    } catch {}
    refresh()
  }
  const endDrag = (c: any, e: PointerEvent) => {
    c.drag = false
    pvDrag = false
    fx?.dragEnd()
    c.a.velocity += Math.max(-60, Math.min(60, (c.svx || 0) * 0.05))
    if (c.moved < 6) {
      if (c.slot >= 0) {
        c.flipped = !c.flipped
        pvFocus = c.flipped ? c.pv : -1
        if (c.flipped) fx?.locate()
        else fx?.release()
      } else {
        ensure(c.pv)
        go(c.pv, false, 'line')
      }
      syncPin()
      refresh()
      return
    }
    if (overLine(e.clientX, e.clientY)) {
      const r = stage.getBoundingClientRect()
      let best = -1
      let bd = 1e9
      slots().forEach((s, i) => {
        const occupied = cards.some((o) => o !== c && o.slot === i)
        const d = Math.abs(slotX(i) - (e.clientX - r.left)) + (occupied ? 500 : 0)
        if (d < bd) {
          bd = d
          best = i
        }
      })
      const occupant = cards.find((o) => o !== c && o.slot === best)
      if (occupant) occupant.slot = -1
      hang(c, best)
      go(c.pv, false, 'line')
    } else {
      c.slot = -1
      c.flipped = false
      if (pvFocus === c.pv) {
        pvFocus = -1
        fx?.release()
      }
      refresh()
    }
    syncPin()
  }
  const moveDrag = (e: PointerEvent) => {
    const c = cards.find((x) => x.drag)
    if (!c) return
    const r = stage.getBoundingClientRect()
    const now = performance.now()
    const evs = e.getCoalescedEvents ? e.getCoalescedEvents() : [e]
    for (const ev of evs) c.samples.push([(ev as PointerEvent).timeStamp || now, (ev as PointerEvent).clientX, (ev as PointerEvent).clientY])
    while (c.samples.length > 2 && now - c.samples[0][0] > 100) c.samples.shift()
    const [vx, vy] = velocityOf(c.samples)
    c.svx = (c.svx || 0) + (vx - (c.svx || 0)) * 0.3
    c.svy = (c.svy || 0) + (vy - (c.svy || 0)) * 0.3
    c.tilt = Math.max(-10, Math.min(10, c.svx * 0.006))
    c.moved += Math.abs(e.clientX - c.px) + Math.abs(e.clientY - c.py)
    c.px = e.clientX - r.left
    c.py = e.clientY - r.top
    if (reduced) {
      const [tx, ty, ta, ts] = targetOf(c, 0)
      snap(c.x, tx)
      snap(c.y, ty)
      snap(c.a, ta)
      snap(c.s, ts)
      render(c)
    } else wake()
  }
  const upDrag = (e: PointerEvent) => {
    const c = cards.find((x) => x.drag)
    if (c) endDrag(c, e)
  }
  const onCardsDown = (e: PointerEvent) => {
    const el = (e.target as HTMLElement).closest('.hang-card') as HTMLElement | null
    if (!el || e.button > 0) return
    if ((e.target as HTMLElement).closest('.hang-cite')) return
    const c = cards.find((x) => x.el === el)
    if (!c) return
    startDrag(c, e)
    e.preventDefault()
  }
  const onPileDown = (e: PointerEvent) => {
    if (e.button > 0) return
    const top = piled()[0]
    if (!top) return
    startDrag(top, e)
    e.preventDefault()
  }
  cardsBox.addEventListener('pointerdown', onCardsDown)
  pileHit.addEventListener('pointerdown', onPileDown)
  cardsBox.addEventListener('pointermove', moveDrag)
  pileHit.addEventListener('pointermove', moveDrag)
  cardsBox.addEventListener('pointerup', upDrag)
  pileHit.addEventListener('pointerup', upDrag)
  cardsBox.addEventListener('pointercancel', upDrag)
  pileHit.addEventListener('pointercancel', upDrag)
  const onCardsClick = (e: Event) => {
    const chip = (e.target as HTMLElement).closest('.hang-cite')
    if (!chip) return
    e.stopPropagation()
    const c = cards.find((x) => x.el === (chip as HTMLElement).closest('.hang-card'))
    if (!c) return
    c.flipped = true
    pvFocus = c.pv
    fx?.locate()
    syncPin()
    refresh()
  }
  cardsBox.addEventListener('click', onCardsClick)
  const keyAct = (e: KeyboardEvent) => {
    if (e.key !== 'Enter' && e.key !== ' ') return
    const el = (e.target as HTMLElement).closest('.hang-card') as HTMLElement | null
    if (el) {
      e.preventDefault()
      const c = cards.find((x) => x.el === el)
      if (!c) return
      if (c.slot >= 0) {
        c.flipped = !c.flipped
        pvFocus = c.flipped ? c.pv : -1
        if (c.flipped) fx?.locate()
        else fx?.release()
      } else {
        ensure(c.pv)
        go(c.pv, false, 'line')
      }
      syncPin()
      refresh()
      return
    }
    if (e.target === pileHit) {
      e.preventDefault()
      const top = piled()[0]
      if (top) {
        ensure(top.pv)
        go(top.pv, false, 'line')
      }
    }
  }
  cardsBox.addEventListener('keydown', keyAct)
  pileHit.addEventListener('keydown', keyAct)
  const onCardsOver = (e: Event) => {
    const el = (e.target as HTMLElement).closest('.hang-card') as HTMLElement | null
    if (!el) return
    const c = cards.find((x) => x.el === el)
    if (c && !c.drag) {
      c.a.velocity += 26
      pvHoverItem = c.pv
      syncPin()
      wake()
    }
  }
  const onCardsOut = (e: Event) => {
    if ((e.target as HTMLElement).closest('.hang-card')) {
      pvHoverItem = -1
      syncPin()
    }
  }
  cardsBox.addEventListener('pointerover', onCardsOver)
  cardsBox.addEventListener('pointerout', onCardsOut)
  const onResize = () => {
    measure()
    refresh()
  }
  window.addEventListener('resize', onResize)
  cleanups.push(() => window.removeEventListener('resize', onResize))

  /* ── 示例轮播 ── */
  PV.forEach((_, i) => {
    const b = document.createElement('button')
    b.type = 'button'
    b.setAttribute('role', 'tab')
    b.setAttribute('aria-label', '示例 ' + (i + 1))
    b.addEventListener('click', () => go(i, true))
    pvDots.appendChild(b)
  })
  const zoneEnter = () => {
    pvHover = true
    if (pvTimer) clearInterval(pvTimer)
  }
  const zoneLeave = () => {
    pvHover = false
    restart()
  }
  lineZone.addEventListener('mouseenter', zoneEnter)
  lineZone.addEventListener('mouseleave', zoneLeave)
  const onVis = () => {
    if (document.hidden && pvTimer) clearInterval(pvTimer)
    else restart()
  }
  document.addEventListener('visibilitychange', onVis)
  cleanups.push(() => document.removeEventListener('visibilitychange', onVis))

  /* ── 姿态跟随 ── */
  const px = gsap.quickTo(stage, 'x', { duration: 0.95, ease: 'power3.out' })
  const py = gsap.quickTo(stage, 'y', { duration: 0.95, ease: 'power3.out' })
  const prx = gsap.quickTo(stage, 'rotationX', { duration: 1.05, ease: 'power3.out' })
  const pry = gsap.quickTo(stage, 'rotationY', { duration: 1.05, ease: 'power3.out' })
  poseCtl = {
    set(x: number, y: number, rx: number, ry: number) {
      px(x)
      py(y)
      prx(rx)
      pry(ry)
    },
  }
  const onPoseMove = (e: PointerEvent) => {
    if (!dragging) return
    const r = lineZone.getBoundingClientRect()
    const dx = Math.min(1, Math.max(-1, (e.clientX - (r.left + r.width / 2)) / (innerWidth / 2)))
    const dy = Math.min(1, Math.max(-1, (e.clientY - (r.top + r.height / 2)) / (innerHeight / 2)))
    poseCtl.set(dx * 12, dy * 8, -dy * 4, dx * 6)
  }
  window.addEventListener('pointermove', onPoseMove, { passive: true })
  cleanups.push(() => window.removeEventListener('pointermove', onPoseMove))

  /* ── 启动 ── */
  measure()
  hang(cards[0], 0)
  hang(cards[3], 1)
  setActive(0)
  const stageInView = stage.getBoundingClientRect().top < innerHeight
  cards.forEach((c, i) => {
    c.birth = stageInView ? performance.now() / 1000 + 1.15 + i * 0.15 : -1e9
    c.op = stageInView ? 0 : 1
  })
  staticRender()
  if (stageInView) wake()
  lineAPI = { ensure, setActive, hang: (pv: number) => ensure(pv), count: () => hung().length, replay }
  apply(0)
  restart()

  /* ── 开场动画（reduced-motion 直接快进到最终态） ── */
  introTl = gsap.timeline()
  introTl
    .fromTo('.curtain-mark', { y: 22, opacity: 0, scale: 0.94 }, { y: 0, opacity: 1, scale: 1, duration: 0.95, ease: 'power4.out' }, 0)
    .fromTo('.curtain-bar i', { scaleX: 0 }, { scaleX: 1, duration: 0.75, ease: 'power2.inOut' }, 0.08)
    .to('.curtain-inner', { yPercent: -18, opacity: 0, duration: 0.6, ease: 'power2.in' }, 0.6)
    .to(curtainRef.value!, { yPercent: -100, duration: 1.45, ease: 'expo.inOut' }, 0.62)
    .to(slabRef.value!, { yPercent: -100, duration: 1.45, ease: 'expo.inOut' }, 0.78)
    .set([slabRef.value!, curtainRef.value!], { display: 'none' })
    .fromTo('.brand-top', { y: -24, opacity: 0 }, { y: 0, opacity: 1, duration: 1.25, ease: 'power4.out' }, 0.85)
    .fromTo('.eyebrow', { clipPath: 'inset(0 100% 0 0)', x: -14, opacity: 0 }, { clipPath: 'inset(0 0% 0 0)', x: 0, opacity: 1, duration: 1.15, ease: 'expo.out' }, 1.0)
    .fromTo('h1 .line-inner', { yPercent: 122, xPercent: -4, y: 0, scaleY: 1.5, skewY: 4.5 }, { yPercent: 0, xPercent: 0, y: 0, scaleY: 1, skewY: 0, duration: 1.85, ease: 'expo.out', stagger: 0.24 }, 1.1)
    .fromTo('.lede', { y: 28, opacity: 0 }, { y: 0, opacity: 1, duration: 1.35, ease: 'power4.out' }, 1.62)
    .fromTo('.console', { opacity: 0 }, { opacity: 1, duration: 0.9, ease: 'power4.out' }, 1.45)
    .fromTo('.line-head', { clipPath: 'inset(0 100% 0 0)', y: 26, opacity: 0 }, { clipPath: 'inset(0 0% 0 0)', y: 0, opacity: 1, duration: 1.25, ease: 'expo.out' }, 1.5)
    .fromTo(rope, { strokeDashoffset: 1500, strokeDasharray: 1500 }, { strokeDashoffset: 0, duration: 1.5, ease: 'expo.inOut' }, 1.55)
    .fromTo(shade, { opacity: 0 }, { opacity: 1, duration: 1.2, ease: 'power4.out' }, 1.85)
    .fromTo('.auth-over', { clipPath: 'inset(0 100% 0 0)', opacity: 0 }, { clipPath: 'inset(0 0% 0 0)', opacity: 1, duration: 1.0, ease: 'expo.out' }, 1.25)
    .fromTo('.head h2', { y: 46, scaleY: 1.28, opacity: 0 }, { y: 0, scaleY: 1, opacity: 1, duration: 1.35, ease: 'expo.out' }, 1.35)
    .fromTo('.head p', { y: 18, opacity: 0 }, { y: 0, opacity: 1, duration: 1.0, ease: 'power4.out' }, 1.55)
    .fromTo('.card', { y: 40, opacity: 0, scale: 0.985 }, { y: 0, opacity: 1, scale: 1, duration: 1.5, ease: 'expo.out' }, 1.43)
    .fromTo('.card .field, .card .remember, .card .submit, .card .terms', { y: 20, opacity: 0 }, { y: 0, opacity: 1, duration: 0.95, ease: 'power4.out', stagger: 0.1 }, 1.75)
    .fromTo('footer span', { y: 20, opacity: 0 }, { y: 0, opacity: 1, duration: 1.2, ease: 'power4.out', stagger: 0.14 }, 2.3)
  if (reduced) introTl.progress(1).kill()
  else cleanups.push(() => introTl!.kill())
})

onBeforeUnmount(() => {
  cleanups.forEach((c) => c())
  cleanups.length = 0
  if (pvTimer) clearInterval(pvTimer)
  liveTween?.kill()
  ScrollTrigger.getAll().forEach((t) => t.kill())
})
</script>

<style scoped>
.login-page {
  --ease: cubic-bezier(0.32, 0.72, 0, 1);
  --ease-out: cubic-bezier(0.22, 0.61, 0.36, 1);
  --bg: #f6f7f8;
  --panel: #ffffff;
  --ink: #14161a;
  --ink-2: #3d434b;
  --muted: #6b7280;
  --faint: #9aa1ab;
  --line: rgba(20, 22, 26, 0.08);
  --line-strong: rgba(20, 22, 26, 0.16);
  --hover: rgba(20, 22, 26, 0.05);
  --accent: #7ab2e8;
  --accent-ink: #2b6cb0;
  --accent-soft: rgba(122, 178, 232, 0.14);
  --danger: #c23b31;
  --danger-soft: rgba(194, 59, 49, 0.08);
  --ok: #2f855a;
  --shadow: 0 1px 2px rgba(15, 18, 22, 0.06);
  --shadow-2: 0 18px 50px -24px rgba(15, 18, 22, 0.28);
  --field: #f1f3f5;
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  background: var(--bg);
  color: var(--ink);
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'PingFang SC', 'Hiragino Sans GB', 'Microsoft YaHei', sans-serif;
  -webkit-font-smoothing: antialiased;
}
.login-page :focus-visible { outline: 2px solid var(--accent); outline-offset: 2px; border-radius: 6px; }

.page {
  flex: 1;
  display: grid;
  grid-template-columns: 1.08fr 0.92fr;
}

/* ===== 左：品牌区 ===== */
.brand {
  position: relative;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: clamp(14px, 2.2vh, 24px);
  padding: clamp(22px, 3.6vh, 40px) clamp(28px, 4vw, 56px) clamp(20px, 3.2vh, 34px);
  background:
    radial-gradient(90% 70% at 82% 90%, rgba(122, 178, 232, 0.16), transparent 62%),
    linear-gradient(168deg, #ffffff 0%, #f2f6fb 62%, #e8f0fa 100%);
  border-right: 1px solid var(--line);
}
.brand::after {
  content: '';
  position: absolute;
  inset: -20%;
  z-index: 0;
  pointer-events: none;
  background: radial-gradient(42% 36% at 72% 20%, rgba(122, 178, 232, 0.16), transparent 70%);
  animation: branddrift 18s ease-in-out infinite alternate;
}
@keyframes branddrift { from { transform: translate3d(-2%, -1%, 0); } to { transform: translate3d(2%, 2%, 0); } }
.brand-top { position: relative; z-index: 2; display: flex; align-items: center; justify-content: space-between; gap: 16px; }
.brand-meta { font-size: 11px; font-weight: 650; letter-spacing: 1.6px; color: var(--faint); }
.logo { display: inline-flex; align-items: center; gap: 11px; }
.logo .mark {
  width: 38px;
  height: 38px;
  border-radius: 11px;
  display: grid;
  place-items: center;
  background: var(--panel);
  border: 1px solid var(--line);
  box-shadow: var(--shadow);
  color: var(--accent-ink);
}
.logo .name { font-size: 16px; font-weight: 650; letter-spacing: 0.2px; }

.hero { position: relative; z-index: 1; width: 100%; flex: 0 1 auto; display: flex; flex-direction: column; gap: clamp(14px, 2.2vh, 24px); }
.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.8px;
  color: var(--accent-ink);
}
.eyebrow .dot { width: 5px; height: 5px; border-radius: 50%; background: var(--accent-ink); }
h1 {
  margin-top: 14px;
  font-size: clamp(28px, 1.4vw + 16px, 44px);
  line-height: 1.1;
  font-weight: 700;
  letter-spacing: -0.8px;
}
h1 .line { display: block; overflow: hidden; }
h1 .line-inner { display: block; transform-origin: 0 100%; transform: translate3d(0, 118%, 0) scaleY(1.42); }
.lede { margin-top: 16px; font-size: 15px; line-height: 1.8; color: var(--muted); max-width: 520px; }

.console { position: relative; z-index: 1; flex: 0 1 auto; display: flex; flex-direction: column; }
.line-zone { position: relative; }
.line-head {
  display: flex;
  align-items: center;
  gap: 9px;
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.6px;
  color: var(--muted);
  margin-bottom: 4px;
}
.lh-dot { width: 6px; height: 6px; border-radius: 50%; background: var(--accent); box-shadow: 0 0 0 3px var(--accent-soft); }
.line-live { display: inline-flex; align-items: baseline; gap: 6px; margin-left: 6px; }
.line-live b { font-size: 12px; font-weight: 700; color: var(--accent-ink); font-variant-numeric: tabular-nums; }
.line-live span { font-size: 10.5px; color: var(--muted); }
.line-hint { margin-left: 10px; font-size: 10px; font-weight: 500; letter-spacing: 0.2px; color: var(--faint); }
.line-stage { position: relative; height: clamp(300px, 40vh, 460px); perspective: 1000px; }
.line-rope { position: absolute; inset: 0; width: 100%; height: 100%; overflow: visible; pointer-events: none; }
.line-rope path:first-child { fill: none; stroke: #b98d5f; stroke-width: 2.5; stroke-linecap: round; }
.line-rope path:last-child { fill: none; stroke: rgba(20, 22, 26, 0.1); stroke-width: 4.5; transform: translateY(2px); }
.line-cards { position: absolute; inset: 0; }
.line-pile {
  position: absolute;
  left: 0;
  top: 0;
  width: 150px;
  height: 150px;
  cursor: grab;
  touch-action: none;
  border-radius: 12px;
}
.line-dots { display: flex; gap: 6px; align-items: center; margin-left: auto; }
.pv-pin {
  margin-left: 10px;
  font-size: 10.5px;
  font-weight: 600;
  letter-spacing: 0.2px;
  color: var(--accent-ink);
  opacity: 0;
  transform: translateY(-3px);
  transition: opacity 0.5s var(--ease), transform 0.5s var(--ease);
}
.line-zone.pinned .pv-pin { opacity: 1; transform: none; }

/* ===== 右：登录/注册 ===== */
.auth {
  position: relative;
  display: grid;
  place-items: center;
  padding: clamp(28px, 4vw, 56px);
  background:
    radial-gradient(64% 46% at 74% 12%, rgba(122, 178, 232, 0.16), transparent 62%),
    radial-gradient(52% 40% at 18% 86%, rgba(122, 178, 232, 0.12), transparent 64%),
    linear-gradient(200deg, #f8fafc 0%, #eef3f9 58%, #e6eef7 100%);
}
.auth::before {
  content: '';
  position: absolute;
  inset: 0;
  pointer-events: none;
  background-image: radial-gradient(rgba(20, 22, 26, 0.045) 1px, transparent 1.4px);
  background-size: 26px 26px;
}
.auth > * { position: relative; }
.auth-shell { display: flex; flex-direction: column; align-items: center; gap: 14px; width: 100%; max-width: 420px; }
.auth-over { font-size: 11px; font-weight: 650; letter-spacing: 2.4px; color: var(--faint); }
.card {
  width: 100%;
  max-width: 420px;
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: 14px;
  box-shadow: var(--shadow-2);
  padding: 30px 28px 26px;
}
.card-logo { display: flex; align-items: center; gap: 11px; margin-bottom: 24px; }
.card-logo .mark {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  display: grid;
  place-items: center;
  background: var(--panel);
  border: 1px solid var(--line);
  box-shadow: var(--shadow);
  color: var(--accent-ink);
}
.card-logo .name { font-size: 15px; font-weight: 650; letter-spacing: 0.2px; }

.tabs {
  position: relative;
  display: grid;
  grid-template-columns: 1fr 1fr;
  gap: 4px;
  background: var(--field);
  border-radius: 11px;
  padding: 4px;
}
.tab-glide {
  position: absolute;
  top: 4px;
  bottom: 4px;
  left: 4px;
  width: calc(50% - 6px);
  background: var(--panel);
  border-radius: 8px;
  box-shadow: var(--shadow);
  transition: transform 0.6s var(--ease);
  pointer-events: none;
}
.tabs.reg .tab-glide { transform: translateX(calc(100% + 4px)); }
.tabs button {
  position: relative;
  z-index: 1;
  border: none;
  background: transparent;
  padding: 9px 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--muted);
  border-radius: 8px;
  transition: color 0.35s var(--ease), background-color 0.35s var(--ease), box-shadow 0.35s var(--ease);
}
.tabs button[aria-selected='true'] { color: var(--ink); }

.head { margin: 24px 0 20px; }
.head h2 { font-size: 22px; font-weight: 700; letter-spacing: -0.3px; }
.head p { margin-top: 7px; font-size: 13px; color: var(--muted); }

form { display: flex; flex-direction: column; gap: 15px; }
.field { display: flex; flex-direction: column; gap: 7px; }
.field > label { font-size: 12.5px; font-weight: 600; color: var(--ink-2); }
.control { position: relative; display: flex; align-items: center; }
.control .lead {
  position: absolute;
  left: 13px;
  color: var(--faint);
  display: grid;
  place-items: center;
  pointer-events: none;
  transition: color 0.35s var(--ease), transform 0.35s var(--ease);
}
.control input {
  width: 100%;
  height: 46px;
  border: 1px solid var(--line-strong);
  border-radius: 10px;
  background: var(--panel);
  color: var(--ink);
  padding: 0 14px 0 40px;
  font: inherit;
  transition: border-color 0.35s var(--ease), box-shadow 0.35s var(--ease);
}
.control input::placeholder { color: var(--faint); }
.control input:hover { border-color: var(--faint); }
.control input:focus { outline: none; border-color: var(--accent); box-shadow: 0 0 0 3px var(--accent-soft); }
.control.has-toggle input { padding-right: 44px; }
.eye {
  position: absolute;
  right: 6px;
  width: 34px;
  height: 34px;
  border: none;
  background: transparent;
  border-radius: 8px;
  color: var(--faint);
  display: grid;
  place-items: center;
  transition: color 0.3s var(--ease), background-color 0.3s var(--ease);
}
.eye:hover { color: var(--ink-2); background: var(--hover); }
/* 显示/隐藏密码时图标重建，入场微动效自然播放（v-if 切节点，不影响布局） */
.eye svg { animation: eyeSwap 0.28s var(--ease) both; }
@keyframes eyeSwap {
  from { opacity: 0; transform: rotate(-22deg) scale(0.84); }
  to { opacity: 1; transform: none; }
}
.field.invalid .control input { border-color: var(--danger); box-shadow: 0 0 0 3px var(--danger-soft); }
.field.shake { animation: fieldshake 0.34s cubic-bezier(0.36, 0.07, 0.19, 0.97); }
@keyframes fieldshake {
  10%, 90% { transform: translateX(-1px); }
  20%, 80% { transform: translateX(2px); }
  30%, 50%, 70% { transform: translateX(-3px); }
  40%, 60% { transform: translateX(3px); }
}
.control:focus-within .lead { color: var(--accent-ink); transform: scale(1.07); }
.caps { display: none; align-items: center; gap: 6px; font-size: 11px; color: #b7791f; }
.caps.on { display: flex; animation: hintIn 0.28s var(--ease) both; }
.meter { display: flex; gap: 4px; margin-top: 2px; }
.meter i { height: 3px; flex: 1; border-radius: 2px; background: var(--field); transition: background-color 0.35s; }
.meter[data-level='1'] i:nth-child(-n+1) { background: var(--danger); }
.meter[data-level='2'] i:nth-child(-n+2) { background: #d69e2e; }
.meter[data-level='3'] i:nth-child(-n+3) { background: var(--accent-ink); }
.meter-note { font-size: 10.5px; color: var(--faint); }
.match { display: none; font-size: 11px; color: var(--ok); }
.match.on { display: block; animation: hintIn 0.28s var(--ease) both; }
.remember {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: -2px 0 2px;
  font-size: 12px;
  color: var(--muted);
  cursor: pointer;
  user-select: none;
}
.remember input { width: 14px; height: 14px; accent-color: var(--accent-ink); cursor: pointer; }
.err { font-size: 12px; color: var(--danger); display: none; }
.field.invalid .err { display: block; animation: hintIn 0.28s var(--ease) both; }
@keyframes hintIn {
  from { opacity: 0; transform: translateY(-4px); }
  to { opacity: 1; transform: none; }
}

.submit {
  margin-top: 4px;
  height: 47px;
  border: none;
  border-radius: 10px;
  background: var(--ink);
  color: #fff;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.16em;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 9px;
  transition: background-color 0.35s var(--ease), transform 0.35s var(--ease), box-shadow 0.35s var(--ease);
}
.submit .label { transition: letter-spacing 0.3s var(--ease); }
.submit:hover { background: #2b3138; transform: translateY(-1px); box-shadow: 0 10px 22px -14px rgba(15, 18, 22, 0.7); }
.submit:active { transform: scale(0.985); }
.submit[disabled] { opacity: 0.72; cursor: default; }
.spin {
  width: 16px;
  height: 16px;
  border-radius: 50%;
  border: 2px solid rgba(255, 255, 255, 0.4);
  border-top-color: #fff;
  display: none;
}
.submit.loading .spin { display: block; animation: spin 0.7s linear infinite, fadeOnly 0.25s var(--ease) both; }
.submit.loading .label { letter-spacing: 0.04em; animation: hintIn 0.3s var(--ease) 0.05s both; }
@keyframes spin { to { transform: rotate(360deg); } }
@keyframes fadeOnly { from { opacity: 0; } to { opacity: 1; } }

.terms { margin-top: 18px; font-size: 12px; line-height: 1.7; color: var(--faint); text-align: center; }
.terms a { color: var(--accent-ink); text-decoration: none; }
.terms a:hover { text-decoration: underline; }

/* ===== 页脚 / toast / 开场幕布 ===== */
footer {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 16px;
  align-items: center;
  justify-content: space-between;
  padding: 16px clamp(24px, 5vw, 72px);
  font-size: 12px;
  color: var(--faint);
  border-top: 1px solid var(--line);
  background: var(--panel);
}
.toast {
  position: fixed;
  left: 50%;
  bottom: 30px;
  transform: translate(-50%, 20px);
  background: var(--ink);
  color: #fff;
  font-size: 13px;
  font-weight: 500;
  padding: 11px 18px;
  border-radius: 10px;
  box-shadow: 0 12px 34px -12px rgba(15, 18, 22, 0.5);
  display: flex;
  align-items: center;
  gap: 9px;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.5s var(--ease), transform 0.5s var(--ease);
  z-index: 50;
}
.toast.show { opacity: 1; transform: translate(-50%, 0); }
.toast .tdot { width: 7px; height: 7px; border-radius: 50%; background: var(--accent); }
.toast.ok .tdot { background: #7fd6a4; }

[data-anim] { opacity: 0; }
.curtain {
  position: fixed;
  inset: 0;
  z-index: 80;
  pointer-events: none;
  display: grid;
  place-items: center;
  background: linear-gradient(158deg, #ffffff 0%, #eef4fc 48%, #e0eafa 100%);
  will-change: transform;
}
.curtain.slab { z-index: 79; background: linear-gradient(158deg, #d7e5f7 0%, #c6d9f2 100%); }
.curtain-inner { display: grid; justify-items: center; gap: 26px; }
.curtain-mark { display: flex; align-items: center; gap: 12px; font-size: 15.5px; font-weight: 650; letter-spacing: 0.3px; color: var(--ink); }
.curtain-mark .cm-box {
  width: 42px;
  height: 42px;
  border-radius: 13px;
  display: grid;
  place-items: center;
  background: var(--panel);
  border: 1px solid var(--line);
  box-shadow: var(--shadow);
  color: var(--accent-ink);
}
.curtain-bar { width: min(220px, 42vw); height: 2px; border-radius: 2px; background: var(--line); overflow: hidden; }
.curtain-bar i { display: block; height: 100%; background: var(--accent-ink); transform: scaleX(0); transform-origin: 0 50%; }
.curtain-edge {
  position: absolute;
  left: 0;
  right: 0;
  bottom: 0;
  height: 2px;
  background: linear-gradient(90deg, transparent, var(--accent) 32%, var(--accent-ink) 68%, transparent);
}
:global(#fxCanvas) {
  position: fixed;
  inset: 0;
  z-index: 65;
  pointer-events: none;
}

/* ===== 响应式 ===== */
@media (max-width: 900px) {
  .page { grid-template-columns: 1fr; }
  .brand { border-right: none; border-bottom: 1px solid var(--line); padding: 22px 20px 26px; gap: 16px; }
  .console { display: none; }
  h1 { font-size: clamp(26px, 7vw, 34px); }
  .auth { padding: 30px 20px 40px; }
}
@media (max-width: 600px) {
  .line-hint,
  .line-zone .pv-pin { display: none; }
  .line-live span { display: none; }
  .line-head { gap: 6px; }
}
@media (max-width: 560px) {
  .card { padding: 28px 22px 24px; border-radius: 16px; }
  footer { justify-content: center; text-align: center; }
}
/* 触屏无真实 hover，去掉悬停位移避免点击后状态粘滞 */
@media (hover: none) {
  .submit:hover { transform: none; box-shadow: none; }
  .eye:hover { background: transparent; }
}
.login-page.reduced .brand::after { animation: none; }
.login-page.reduced .field.shake { animation: none; }
.login-page.reduced .eye svg,
.login-page.reduced .field.invalid .err,
.login-page.reduced .caps.on,
.login-page.reduced .match.on,
.login-page.reduced .submit.loading .spin,
.login-page.reduced .submit.loading .label { animation: none; }
.login-page.reduced [data-anim] { opacity: 1; }
.login-page.reduced h1 .line-inner { transform: none; }
.login-page.reduced .curtain { display: none; }
.login-page.reduced .line-rope path:first-child { fill: none; stroke: #b98d5f; stroke-width: 2.5; stroke-linecap: round; }
.login-page.reduced .line-rope path:last-child { fill: none; stroke: rgba(20, 22, 26, 0.1); stroke-width: 4.5; transform: translateY(2px); }
.login-page.reduced .tab-glide { transition: none; }
.login-page.reduced .toast,
.login-page.reduced .submit,
.login-page.reduced .control input,
.login-page.reduced .eye,
.login-page.reduced .hang-inner,
.login-page.reduced .line-dots button { transition: none; }
</style>

<style>
/* 晾晒架卡片与轮播圆点为运行时动态创建，scoped 属性选择器无法命中，样式必须全局 */
.line-pile:active { cursor: grabbing; }
.pile-note { position: absolute; left: 14px; bottom: 4px; font-size: 10px; color: var(--faint); letter-spacing: 0.3px; }
.hang-card {
  position: absolute;
  left: 0;
  top: 0;
  width: 150px;
  transform-origin: 50% 0;
  will-change: transform, opacity;
  cursor: grab;
  touch-action: none;
}
.hang-card.in-pile { cursor: grab; }
.hang-card.drag { cursor: grabbing; }
.hang-inner { position: relative; transform-style: preserve-3d; transition: transform 0.8s var(--ease); }
.hang-card.flipped .hang-inner { transform: rotateY(180deg); }
.hang-face {
  position: relative;
  backface-visibility: hidden;
  -webkit-backface-visibility: hidden;
  background: var(--panel);
  border: 1px solid var(--line);
  border-radius: 10px;
  box-shadow: 0 14px 30px -18px rgba(15, 18, 22, 0.35);
  padding: 14px 12px 10px;
}
.hang-back {
  position: absolute;
  inset: 0;
  transform: rotateY(180deg);
  display: flex;
  flex-direction: column;
  justify-content: center;
  gap: 6px;
  background: linear-gradient(160deg, #2b6cb0, #7ab2e8);
  color: #fff;
  text-align: center;
}
.hang-back b { font-size: 22px; font-weight: 800; letter-spacing: -0.6px; }
.hang-back span { font-size: 10px; line-height: 1.5; opacity: 0.9; padding: 0 10px; }
.hang-back i { font-style: normal; font-size: 9px; opacity: 0.7; }
.hang-pin { position: absolute; left: 50%; top: -18px; transform: translateX(-50%); width: 14px; height: 26px; z-index: 2; }
.hang-q { font-size: 12px; font-weight: 700; color: var(--ink); line-height: 1.45; }
.hang-a { margin-top: 6px; font-size: 10.5px; line-height: 1.6; color: var(--ink-2); }
.hang-cite {
  margin-top: 8px;
  font-size: 10px;
  color: var(--accent-ink);
  text-decoration: underline;
  text-decoration-color: rgba(43, 108, 176, 0.35);
  text-underline-offset: 3px;
  cursor: pointer;
}
.hang-cite.link { animation: citeflash 0.95s cubic-bezier(0.22, 0.61, 0.36, 1); }
@keyframes citeflash { from { box-shadow: 0 0 0 0 rgba(122, 178, 232, 0.5); } to { box-shadow: 0 0 0 14px rgba(122, 178, 232, 0); } }
.hang-tag { margin-top: 8px; padding-top: 7px; border-top: 1px solid var(--line); font-size: 9.5px; color: var(--faint); display: flex; gap: 6px; align-items: center; }
.hang-card.is-active .hang-face { border-color: rgba(43, 108, 176, 0.45); box-shadow: 0 16px 34px -18px rgba(43, 108, 176, 0.5); }
.line-dots button {
  width: 6px;
  height: 6px;
  padding: 0;
  border: none;
  border-radius: 3px;
  background: var(--line-strong);
  transition: width 0.45s var(--ease), background-color 0.3s var(--ease);
}
.line-dots button:hover { background: var(--faint); }
.line-dots button.on { width: 16px; background: var(--accent-ink); }
</style>
