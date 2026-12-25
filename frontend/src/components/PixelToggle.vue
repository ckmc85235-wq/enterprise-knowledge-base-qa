<template>
  <button
    ref="root"
    class="pixel-toggle"
    role="switch"
    :aria-checked="isDay"
    aria-label="切换日夜模式"
    :style="{ width: `${width}px`, height: `${height}px` }"
    @keydown.space.prevent="toggle"
    @keydown.enter.prevent="toggle"
    @pointerdown="onDown"
    @pointermove="onMove"
    @pointerup="onUp"
    @pointercancel="onCancel"
  >
    <canvas ref="canvas" :style="{ width: `${width}px`, height: `${height}px` }" />
  </button>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = withDefaults(defineProps<{ modelValue?: boolean; width?: number; reducedMotion?: boolean }>(), {
  modelValue: false,
  width: 92,
  reducedMotion: false,
})
const emit = defineEmits<{ (e: 'update:modelValue', v: boolean): void }>()

const isDay = ref(props.modelValue)
const width = computed(() => props.width)
const height = computed(() => Math.round(props.width * (226 / 432)))

const root = ref<HTMLButtonElement | null>(null)
const canvas = ref<HTMLCanvasElement | null>(null)

let ctx: CanvasRenderingContext2D | null = null
let raf = 0
let dpr = 1
let W = 0
let H = 0

const THEME_NIGHT = { bg0: '#212123', bg1: '#0d0d0e', track: '#1b1b1d', slideA: '#3a3a3d', slideB: '#1c1c1f', ink: '#f6f1e4', glow: '#6f86ff' }
const THEME_DAY = { bg0: '#ececea', bg1: '#cdcdcc', track: '#e6e6e6', slideA: '#fbfbfa', slideB: '#e2e2e1', ink: '#3a3a3c', glow: '#ffa82e' }

let t = props.modelValue ? 1 : 0
let tTarget = t
let pos = t
let posTarget = t
let posVel = 0
let pressed = 0
let pressedTarget = 0
let dragging = false
let moved = false
let downX = 0
let downPos = 0

type Cell = { x: number; y: number; a: number }
const moonCells: Cell[] = []
const sunCells: Cell[] = []
;(() => {
  for (let y = -8; y <= 8; y++) {
    for (let x = -8; x <= 8; x++) {
      if (Math.hypot(x, y) > 6.6) continue
      if (Math.hypot(x - 3.3, y + 2.4) > 5.4) moonCells.push({ x, y, a: 1 })
      else if ((x + y) % 2 === 0) moonCells.push({ x, y, a: 0.15 })
    }
  }
  moonCells.push({ x: 7, y: -7, a: 1 })
  for (const [dx, dy] of [[1, 0], [-1, 0], [0, 1], [0, -1]]) moonCells.push({ x: 7 + dx, y: -7 + dy, a: 0.45 })

  for (let y = -8; y <= 8; y++) {
    for (let x = -8; x <= 8; x++) {
      if (Math.hypot(x, y) <= 3.7) sunCells.push({ x, y, a: 1 })
    }
  }
  for (let i = 0; i < 8; i++) {
    const ang = (Math.PI / 4) * i
    const axial = i % 2 === 0
    const radii = axial ? [5.6, 6.6, 7.6] : [5.9, 7.2]
    for (const r of radii) {
      const x = Math.round(Math.cos(ang) * r)
      const y = Math.round(Math.sin(ang) * r)
      if (!sunCells.some((c) => c.x === x && c.y === y)) sunCells.push({ x, y, a: 1 })
    }
  }
})()

type Particle = { mx: number; my: number; sx: number; sy: number; ax: number; ay: number; a: number }
const particles: Particle[] = (() => {
  const total = Math.max(moonCells.length, sunCells.length) + 20
  const list: Particle[] = []
  for (let i = 0; i < total; i++) {
    const m = moonCells[i % moonCells.length]
    const s = sunCells[i % sunCells.length]
    const ang = Math.random() * Math.PI * 2
    const rad = Math.sqrt(Math.random())
    list.push({
      mx: m.x,
      my: m.y,
      sx: s.x,
      sy: s.y,
      ax: Math.cos(ang) * rad * 12,
      ay: Math.sin(ang) * rad * 10,
      a: Math.min(m.a, s.a),
    })
  }
  return list
})()

function clamp(v: number, lo = 0, hi = 1) {
  return Math.max(lo, Math.min(hi, v))
}
function lerp(a: number, b: number, k: number) {
  return a + (b - a) * k
}
function mix(c1: string, c2: string, k: number) {
  const p = (c: string) => [parseInt(c.slice(1, 3), 16), parseInt(c.slice(3, 5), 16), parseInt(c.slice(5, 7), 16)]
  const [r1, g1, b1] = p(c1)
  const [r2, g2, b2] = p(c2)
  return `rgb(${Math.round(lerp(r1, r2, k))},${Math.round(lerp(g1, g2, k))},${Math.round(lerp(b1, b2, k))})`
}
function roundRect(c: CanvasRenderingContext2D, x: number, y: number, w: number, h: number, r: number) {
  const rr = Math.min(r, w / 2, h / 2)
  c.beginPath()
  c.moveTo(x + rr, y)
  c.arcTo(x + w, y, x + w, y + h, rr)
  c.arcTo(x + w, y + h, x, y + h, rr)
  c.arcTo(x, y + h, x, y, rr)
  c.arcTo(x, y, x + w, y, rr)
  c.closePath()
}

function resize() {
  const el = canvas.value
  if (!el) return
  dpr = Math.min(2, window.devicePixelRatio || 1)
  W = width.value
  H = height.value
  el.width = Math.round(W * dpr)
  el.height = Math.round(H * dpr)
  ctx = el.getContext('2d')
  ctx?.setTransform(dpr, 0, 0, dpr, 0, 0)
}

function geometry() {
  const padY = H * 0.075
  const track = { x: 1.5, y: 1.5, w: W - 3, h: H - 3, r: (H - 3) / 2 }
  const size = track.h - padY * 2
  const x0 = track.x + padY + size / 2
  const x1 = track.x + track.w - padY - size / 2
  return { track, size, x: lerp(x0, x1, pos), cy: track.y + track.h / 2, x0, x1 }
}

function draw() {
  const c = ctx
  if (!c) return
  const { track, size, x, cy } = geometry()
  const night = THEME_NIGHT
  const day = THEME_DAY
  const bg0 = mix(night.bg0, day.bg0, t)
  const bg1 = mix(night.bg1, day.bg1, t)
  const ink = mix(night.ink, day.ink, t)
  const glow = mix(night.glow, day.glow, t)

  c.clearRect(0, 0, W, H)

  c.save()
  roundRect(c, track.x, track.y, track.w, track.h, track.r)
  c.clip()
  c.save()
  roundRect(c, track.x, track.y, track.w, track.h, track.r)
  c.clip()
  const g = c.createRadialGradient(W * 0.92, -H * 0.08, H * 0.05, W * 0.5, H * 0.5, H * 1.55)
  g.addColorStop(0, bg0)
  g.addColorStop(1, bg1)
  c.fillStyle = g
  c.fillRect(0, 0, W, H)
  c.restore()
  c.restore()

  c.save()
  c.shadowColor = 'rgba(0,0,0,0.35)'
  c.shadowBlur = 8
  c.shadowOffsetY = 4
  c.fillStyle = mix(night.track, day.track, t)
  roundRect(c, track.x, track.y, track.w, track.h, track.r)
  c.fill()
  c.restore()

  c.strokeStyle = t > 0.5 ? 'rgba(255,255,255,0.55)' : 'rgba(255,255,255,0.10)'
  c.lineWidth = 1
  roundRect(c, track.x + 0.5, track.y + 0.5, track.w - 1, track.h - 1, track.r)
  c.stroke()

  const radius = (size / 2) * (1 - 0.055 * pressed)
  c.save()
  c.beginPath()
  c.arc(x, cy, radius + 2, Math.PI * 1.18, Math.PI * 1.82)
  c.strokeStyle = glow
  c.globalAlpha = 0.55
  c.lineWidth = 1.8
  c.shadowColor = glow
  c.shadowBlur = 9
  c.stroke()
  c.restore()

  const sg = c.createLinearGradient(x, cy - radius, x, cy + radius)
  sg.addColorStop(0, mix(night.slideA, day.slideA, t))
  sg.addColorStop(1, mix(night.slideB, day.slideB, t))
  c.save()
  c.shadowColor = 'rgba(0,0,0,0.28)'
  c.shadowBlur = 6
  c.shadowOffsetY = 2
  c.fillStyle = sg
  roundRect(c, x - radius, cy - radius, radius * 2, radius * 2, radius * 0.62)
  c.fill()
  c.restore()

  c.strokeStyle = t > 0.5 ? 'rgba(255,255,255,0.8)' : 'rgba(255,255,255,0.16)'
  c.lineWidth = 1
  roundRect(c, x - radius + 0.5, cy - radius + 0.5, radius * 2 - 1, radius * 2 - 1, radius * 0.62)
  c.stroke()

  const step = size * 0.05
  const spread = clamp(1 - Math.abs(2 * t - 1) * 1.6)
  c.fillStyle = ink
  for (const p of particles) {
    const bx = lerp(p.mx, p.sx, t)
    const by = lerp(p.my, p.sy, t)
    const px = x + (bx + (p.ax - bx) * spread) * step
    const py = cy + (by + (p.ay - by) * spread) * step
    const alpha = clamp(p.a * (1 - spread * 0.55))
    if (alpha <= 0.02) continue
    c.globalAlpha = alpha
    c.fillRect(px - step * 0.41, py - step * 0.41, step * 0.82, step * 0.82)
  }
  c.globalAlpha = 1
}

function frame(now: number) {
  const dt = Math.min(0.033, (now - (frame as any).last || 16) / 1000)
  ;(frame as any).last = now

  pressed += (pressedTarget - pressed) * (1 - Math.exp(-(pressedTarget > pressed ? 30 : 21) * dt))
  pressed += (pressedTarget - pressed) * (1 - Math.exp(-(pressedTarget > pressed ? 30 : 21) * dt))
  t += (tTarget - t) * (1 - Math.exp(-(tTarget > t ? 14 : 18) * dt))
  if (Math.abs(tTarget - t) < 0.001) t = tTarget

  if (!dragging) {
    const k = 224
    const damp = 15.5
    const steps = 4
    const h = dt / steps
    for (let i = 0; i < steps; i++) {
      const acc = (posTarget - pos) * k - posVel * damp
      posVel += acc * h
      pos += posVel * h
    }
  }

  draw()

  const settled = Math.abs(tTarget - t) < 0.002 && Math.abs(posTarget - pos) < 0.001 && Math.abs(posVel) < 0.01 && pressed < 0.01 && !dragging
  if (settled) {
    raf = 0
    ;(frame as any).last = 0
    return
  }
  raf = requestAnimationFrame(frame)
}

function kick() {
  if (!raf) raf = requestAnimationFrame(frame)
}

function setDay(v: boolean) {
  isDay.value = v
  tTarget = v ? 1 : 0
  posTarget = v ? 1 : 0
  if (props.reducedMotion || window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    t = tTarget
    pos = posTarget
    posVel = 0
    draw()
    return
  }
  kick()
}

function toggle() {
  emit('update:modelValue', !isDay.value)
}

function onDown(e: PointerEvent) {
  ;(e.currentTarget as HTMLElement).setPointerCapture(e.pointerId)
  dragging = true
  moved = false
  pressedTarget = 1
  pressedTarget = 1
  downX = e.clientX
  downPos = pos
  kick()
}

function onMove(e: PointerEvent) {
  if (!dragging) return
  const { x0, x1 } = geometry()
  const travel = Math.max(1, x1 - x0)
  const dx = e.clientX - downX
  if (Math.abs(dx) > 3) moved = true
  if (!moved) return
  let next = downPos + dx / travel
  if (next < 0) next = -Math.pow(-next, 0.6) * 0.05
  if (next > 1) next = 1 + Math.pow(next - 1, 0.6) * 0.05
  pos = clamp(next, -0.05, 1.05)
  posTarget = pos
  tTarget = 1 / (1 + Math.exp(-(pos - 0.5) / 0.07))
  t += (tTarget - t) * 0.35
  kick()
}

function onUp(e: PointerEvent) {
  if (!dragging) return
  dragging = false
  pressedTarget = 0
  const { x0, x1 } = geometry()
  const travel = Math.max(1, x1 - x0)
  if (!moved) {
    emit('update:modelValue', !isDay.value)
    return
  }
  const target = pos > 0.5
  posTarget = target ? 1 : 0
  emit('update:modelValue', target)
  void e
}

function onCancel() {
  dragging = false
  pressedTarget = 0
  pressedTarget = 0
  posTarget = isDay.value ? 1 : 0
  tTarget = isDay.value ? 1 : 0
  kick()
}

watch(
  () => props.modelValue,
  (v) => setDay(v)
)

let ro: ResizeObserver | null = null
onMounted(() => {
  resize()
  draw()
  ro = new ResizeObserver(() => {
    resize()
    draw()
  })
  if (root.value) ro.observe(root.value)
})

onBeforeUnmount(() => {
  if (raf) cancelAnimationFrame(raf)
  raf = 0
  ro?.disconnect()
  ro = null
  ctx = null
})
</script>

<style scoped>
.pixel-toggle {
  flex: none;
  border: 0;
  padding: 0;
  background: transparent;
  border-radius: 999px;
  cursor: pointer;
  line-height: 0;
  touch-action: pan-y;
}
.pixel-toggle:focus-visible {
  outline: 2px solid var(--kb-accent, #5b5bd6);
  outline-offset: 2px;
}
.pixel-toggle canvas {
  display: block;
  border-radius: 999px;
}
</style>
