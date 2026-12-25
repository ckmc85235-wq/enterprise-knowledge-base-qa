<template>
  <span
    class="lattice-loader"
    :data-status="status"
    :data-shape="shape"
    :data-glow="glow ? '' : undefined"
    :style="cssVars"
  >
    <span class="lattice-loader__grid" aria-hidden="true">
      <span class="lattice-loader__layer lattice-loader__run">
        <span
          v-for="(unit, i) in pat.cells"
          :key="'r' + i"
          class="lattice-loader__cell"
          :data-hole="unit == null ? '' : undefined"
          :data-lit="pat.lit && pat.lit !== 0.62 ? Math.round(pat.lit * 100) : undefined"
          :style="unit == null ? undefined : { animationDelay: `${Math.round(unit * d)}ms` }"
        />
      </span>
      <span class="lattice-loader__layer lattice-loader__mark">
        <span
          v-for="(_, i) in pat.cells"
          :key="'m' + i"
          class="lattice-loader__cell"
          :data-on="MARKS[n][mark].includes(i) ? '' : undefined"
        />
      </span>
    </span>
    <span class="lattice-loader__label" aria-hidden="true">
      <span class="lattice-loader__text" :data-active="status === 'working' ? '' : undefined">
        {{ label }}
      </span>
      <span class="lattice-loader__text" :data-active="status === 'done' ? '' : undefined">
        {{ doneLabel }}
      </span>
      <span class="lattice-loader__text" :data-active="status === 'error' ? '' : undefined">
        {{ errorLabel }}
      </span>
    </span>
    <span v-if="showTimer" ref="timerRef" class="lattice-loader__timer" aria-hidden="true">0.0s</span>
    <span class="lattice-loader__sr" role="status">{{ announce }}</span>
  </span>
</template>

<script setup lang="ts">
// React Bits LatticeLoader 的 Vue 3 移植（纯 CSS 动画 + 计时器）
import { computed, onBeforeUnmount, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    label?: string
    doneLabel?: string
    errorLabel?: string
    status?: 'working' | 'done' | 'error'
    pattern?: string
    grid?: 3 | 4
    shape?: 'square' | 'round'
    color?: string
    doneColor?: string
    errorColor?: string
    cellSize?: number
    gap?: number
    fontSize?: number
    step?: number
    idleOpacity?: number
    glow?: boolean
    showTimer?: boolean
    elapsed?: number
  }>(),
  {
    label: 'Thinking',
    doneLabel: 'Done in',
    errorLabel: 'Failed after',
    status: 'working',
    pattern: 'orbit',
    grid: 3,
    shape: 'round',
    color: 'currentColor',
    doneColor: '#22c55e',
    errorColor: '#ef4444',
    cellSize: 6,
    gap: 2,
    fontSize: 14,
    step: 90,
    idleOpacity: 0.15,
    glow: false,
    showTimer: true,
  }
)

const PATTERNS: Record<string, Record<number, { cells: (number | null)[]; loop: number; scale: number; lit?: number }>> = {
  arrow: { 3: { cells: [1, 2, 3, 0, 1, 2, 1, 2, 3], loop: 7.2, scale: 1 } },
  dots: { 3: { cells: [0, 1, 2, 0, 1, 2, 0, 1, 2], loop: 3, scale: 2.4 } },
  ripple: { 3: { cells: [2, 1, 2, 1, 0, 1, 2, 1, 2], loop: 4.8, scale: 1.5 } },
  spiral: { 3: { cells: [0, 1, 2, 7, 8, 3, 6, 5, 4], loop: 9, scale: 1.2, lit: 0.35 } },
  orbit: {
    3: { cells: [0, 1, 2, 7, null, 3, 6, 5, 4], loop: 8, scale: 1.2 },
    4: { cells: [0, 1, 2, 3, 11, null, null, 4, 10, null, null, 5, 9, 8, 7, 6], loop: 6, scale: 1.2, lit: 0.45 },
  },
  snake: {
    3: { cells: [0, 1, 2, 5, 4, 3, 6, 7, 8], loop: 9, scale: 1, lit: 0.35 },
    4: { cells: [0, 1, 2, 3, 7, 6, 5, 4, 8, 9, 10, 11, 15, 14, 13, 12], loop: 16, scale: 1, lit: 0.25 },
  },
  sweep: { 4: { cells: [0, 1, 2, 3, 1, 2, 3, 4, 2, 3, 4, 5, 3, 4, 5, 6], loop: 5, scale: 1, lit: 0.45 } },
  spin: { 4: { cells: [0, 0, 1, 1, 0, 0, 1, 1, 3, 3, 2, 2, 3, 3, 2, 2], loop: 4, scale: 1.6, lit: 0.35 } },
  rain: { 4: { cells: [0, 2, 1, 3, 1, 3, 2, 4, 2, 4, 3, 5, 3, 5, 4, 6], loop: 4, scale: 1.2, lit: 0.35 } },
  pulse: { 4: { cells: [2, 1, 1, 2, 1, 0, 0, 1, 1, 0, 0, 1, 2, 1, 1, 2], loop: 2.4, scale: 2.5, lit: 0.45 } },
}
const DEFAULT_PATTERN: Record<number, string> = { 3: 'orbit', 4: 'sweep' }
const MARKS: Record<number, { done: number[]; error: number[] }> = {
  3: { done: [2, 3, 5, 7], error: [0, 2, 4, 6, 8] },
  4: { done: [7, 8, 10, 13], error: [0, 3, 5, 6, 9, 10, 12, 15] },
}

const n = computed(() => (props.grid === 4 ? 4 : 3))
const pat = computed(() => {
  const named = PATTERNS[props.pattern]
  const p = (named && named[n.value]) || PATTERNS[DEFAULT_PATTERN[n.value]][n.value]
  return p
})
const mark = computed(() => (props.status === 'working' ? 'done' : props.status))
const d = computed(() => props.step * pat.value.scale)
const cycle = computed(() => Math.round(pat.value.loop * d.value))

const timerRef = ref<HTMLElement>()
const ds = ref(0)
let intervalId: ReturnType<typeof setInterval> | null = null
const startedAt = ref(0)

const announce = computed(() =>
  props.status === 'working'
    ? `${props.label}, in progress`
    : `${props.status === 'done' ? props.doneLabel : props.errorLabel}${props.showTimer ? ` ${fmt(ds.value / 10)}` : ''}`
)

function fmt(ds10: number) {
  return ds10 < 600 ? `${ds10.toFixed(1)}s` : `${Math.floor(ds10 / 600)}m ${((ds10 % 600) / 10).toFixed(1)}s`
}

function paint(ds10: number) {
  ds.value = ds10
  if (timerRef.value) timerRef.value.textContent = fmt(ds10)
}

watch(
  () => [props.status, props.elapsed],
  () => {
    if (props.status !== 'working') {
      if (intervalId) clearInterval(intervalId)
      intervalId = null
      return
    }
    startedAt.value = performance.now()
    paint(0)
    if (intervalId) clearInterval(intervalId)
    intervalId = setInterval(() => paint(Math.floor((performance.now() - startedAt.value) / 100)), 100)
  },
  { immediate: true }
)
onBeforeUnmount(() => intervalId && clearInterval(intervalId))

const cssVars = computed(() => ({
  '--ll-n': n.value,
  '--ll-cell': `${props.cellSize}px`,
  '--ll-gap': `${props.gap}px`,
  '--ll-font': `${props.fontSize}px`,
  '--ll-color': props.color,
  '--ll-mark': props.status === 'error' ? props.errorColor : props.doneColor,
  '--ll-idle': String(props.idleOpacity),
  '--ll-glow': props.color === 'currentColor' ? 'currentColor' : props.color,
  '--ll-mark-glow': props.status === 'error' ? props.errorColor : props.doneColor,
  '--ll-cycle': `${cycle.value}ms`,
}))
</script>

<style scoped>
.lattice-loader {
  --ll-peak: 1;
  --ll-ease-out: cubic-bezier(0.23, 1, 0.32, 1);
  --ll-ease-in-out: cubic-bezier(0.77, 0, 0.175, 1);
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: calc(var(--ll-font) * 0.625);
  font-family: inherit;
  font-size: var(--ll-font);
  line-height: 1;
}
.lattice-loader__grid {
  display: grid;
  flex: none;
}
.lattice-loader__layer {
  grid-area: 1 / 1;
  display: grid;
  grid-template-columns: repeat(var(--ll-n), var(--ll-cell));
  gap: var(--ll-gap);
}
.lattice-loader__cell {
  width: var(--ll-cell);
  height: var(--ll-cell);
  border-radius: max(1px, calc(var(--ll-cell) * 0.25));
  background: var(--ll-color);
  opacity: var(--ll-idle);
}
.lattice-loader[data-shape='round'] .lattice-loader__cell {
  border-radius: 50%;
}
.lattice-loader__run .lattice-loader__cell {
  animation: lattice-on var(--ll-cycle) var(--ll-ease-in-out) infinite;
}
.lattice-loader__run .lattice-loader__cell[data-lit='45'] {
  animation-name: lattice-on-45;
}
.lattice-loader__run .lattice-loader__cell[data-lit='35'] {
  animation-name: lattice-on-35;
}
.lattice-loader__run .lattice-loader__cell[data-lit='25'] {
  animation-name: lattice-on-25;
}
.lattice-loader__run .lattice-loader__cell[data-hole] {
  animation: none;
  opacity: calc(var(--ll-idle) * 0.47);
}
.lattice-loader__mark {
  opacity: 0;
  transform: scale(0.9);
  transform-origin: center;
  transition:
    opacity 160ms var(--ll-ease-out),
    transform 160ms var(--ll-ease-out);
}
.lattice-loader__mark .lattice-loader__cell {
  transition:
    opacity 200ms ease,
    background-color 200ms ease;
}
.lattice-loader__mark .lattice-loader__cell[data-on] {
  background: var(--ll-mark);
  opacity: var(--ll-peak);
}
.lattice-loader:not([data-status='working']) .lattice-loader__run {
  opacity: 0;
}
.lattice-loader:not([data-status='working']) .lattice-loader__run .lattice-loader__cell {
  animation-play-state: paused;
}
.lattice-loader:not([data-status='working']) .lattice-loader__mark {
  opacity: 1;
  transform: none;
  transition:
    opacity 200ms ease,
    transform 200ms var(--ll-ease-out);
}
.lattice-loader__label {
  position: relative;
  display: inline-block;
  font-weight: 500;
}
.lattice-loader__text {
  position: absolute;
  top: 0;
  left: 0;
  white-space: nowrap;
  opacity: 0;
  filter: blur(2px);
  transition:
    opacity 200ms ease,
    filter 200ms ease;
}
.lattice-loader__text[data-active] {
  position: static;
  opacity: 1;
  filter: blur(0);
}
.lattice-loader__timer {
  font-family: ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: calc(var(--ll-font) * 0.875);
  font-variant-numeric: tabular-nums;
  opacity: 0.6;
}
.lattice-loader__sr {
  position: absolute;
  width: 1px;
  height: 1px;
  margin: -1px;
  padding: 0;
  border: 0;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}
@keyframes lattice-on {
  0%,
  100% {
    opacity: var(--ll-idle);
  }
  18%,
  42% {
    opacity: var(--ll-peak);
  }
  62% {
    opacity: var(--ll-idle);
  }
}
@keyframes lattice-on-45 {
  0%,
  100% {
    opacity: var(--ll-idle);
  }
  13%,
  31% {
    opacity: var(--ll-peak);
  }
  45% {
    opacity: var(--ll-idle);
  }
}
@keyframes lattice-on-35 {
  0%,
  100% {
    opacity: var(--ll-idle);
  }
  10%,
  24% {
    opacity: var(--ll-peak);
  }
  35% {
    opacity: var(--ll-idle);
  }
}
@keyframes lattice-on-25 {
  0%,
  100% {
    opacity: var(--ll-idle);
  }
  7%,
  17% {
    opacity: var(--ll-peak);
  }
  25% {
    opacity: var(--ll-idle);
  }
}
@media (prefers-reduced-motion: reduce) {
  .lattice-loader__run {
    --ll-peak: 0.7;
  }
  .lattice-loader__run .lattice-loader__cell {
    animation-delay: 0ms !important;
    animation-duration: 1400ms !important;
  }
}
</style>
