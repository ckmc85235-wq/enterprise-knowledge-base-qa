<template>
  <div
    class="thought-line"
    :data-working="isWorking ? '' : undefined"
    :data-open="open && hasTrace ? '' : undefined"
    :style="vars"
  >
    <component
      :is="toggle ? 'button' : 'div'"
      class="thought-line__head"
      :data-toggle="toggle ? '' : undefined"
      v-bind="toggle ? { type: 'button', 'aria-expanded': open } : {}"
      @click="onToggle"
    >
      <span v-if="glyph !== 'none'" class="thought-line__glyph" aria-hidden="true">
        <svg v-if="glyph === 'sparkle'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M11 3.5l1.7 4.6 4.6 1.7-4.6 1.7L11 16.1l-1.7-4.6-4.6-1.7 4.6-1.7z" />
          <path d="M18.6 14.6l.8 2 2 .8-2 .8-.8 2-.8-2-2-.8 2-.8z" />
        </svg>
        <span v-else class="thought-line__dot" />
      </span>
      <span ref="stackRef" class="thought-line__label" aria-hidden="true">
        <span ref="workRef" class="thought-line__text" :data-active="isWorking ? '' : undefined">
          <span class="thought-line__breath" :data-shimmer="sheen ? '' : undefined">{{ label }}</span>
        </span>
        <span ref="doneRef" class="thought-line__text thought-line__text--done" :data-active="isWorking ? undefined : ''">
          {{ doneText }}
        </span>
      </span>
      <span v-if="showTimer" ref="timerRef" class="thought-line__timer" :data-done="isWorking ? undefined : ''" aria-hidden="true">0.0s</span>
      <span v-if="collapsible" class="thought-line__chevron" :data-on="hasTrace ? '' : undefined" aria-hidden="true">
        <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <path d="m6 9 6 6 6-6" />
        </svg>
      </span>
      <span class="thought-line__sr" role="status">{{ announce }}</span>
    </component>
    <div v-if="hasTrace" class="thought-line__trace" :data-open="open ? '' : undefined" :aria-hidden="!open">
      <div class="thought-line__fold">
        <div class="thought-line__steps">
          <div
            v-for="(text, i) in steps"
            :key="i + '-' + text"
            class="thought-line__step"
            :data-done="!isWorking || i < steps.length - 1 ? '' : undefined"
          >
            <span class="thought-line__mark" aria-hidden="true">
              <svg v-if="!isWorking || i < steps.length - 1" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round">
                <path d="M4 12.5l5 5L20 6.5" />
              </svg>
              <i v-else class="thought-line__pulse" />
            </span>
            <span class="thought-line__step-text">{{ text }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'

const props = withDefaults(
  defineProps<{
    label?: string
    doneLabel?: string
    glyph?: 'sparkle' | 'dot' | 'none'
    steps?: string[]
    collapsible?: boolean
    collapseOnSettle?: boolean
    color?: string
    glyphColor?: string
    fontSize?: number
    breathPeriod?: number
    breathDepth?: number
    shimmer?: boolean
    shimmerDuration?: number
    settleDuration?: number
    settleBlur?: number
    working?: boolean
    settleAfter?: number
    elapsed?: number
    showTimer?: boolean
  }>(),
  {
    label: '思考中',
    doneLabel: '',
    glyph: 'dot',
    steps: () => [],
    collapsible: true,
    collapseOnSettle: true,
    color: 'currentColor',
    glyphColor: '',
    fontSize: 16,
    breathPeriod: 1.6,
    breathDepth: 0.45,
    shimmer: true,
    shimmerDuration: 1.8,
    settleDuration: 350,
    settleBlur: 2,
    working: true,
    settleAfter: 0,
    elapsed: undefined,
    showTimer: true,
  }
)

const mql = window.matchMedia('(prefers-reduced-motion: reduce)')
const reduce = ref(mql.matches)
const onMql = (e: MediaQueryListEvent) => (reduce.value = e.matches)
onMounted(() => mql.addEventListener('change', onMql))
onBeforeUnmount(() => mql.removeEventListener('change', onMql))

const autoSettled = ref(false)
const isWorking = computed(() => props.working && !autoSettled.value)
watch(
  () => props.working,
  w => {
    if (w) autoSettled.value = false
  }
)
const open = ref(true)
watch(isWorking, w => {
  if (w) open.value = true
  else if (props.collapseOnSettle) open.value = false
})

const hasTrace = computed(() => props.steps.length > 0)
const toggle = computed(() => hasTrace.value && props.collapsible)
const sheen = computed(() => props.shimmer && !reduce.value)
const depth = computed(() => (reduce.value ? Math.min(props.breathDepth, 0.2) : props.breathDepth))
const period = computed(() => (reduce.value ? props.breathPeriod * 1.5 : props.breathPeriod))
const trough = computed(() => 1 - depth.value)
const doneText = computed(() => props.doneLabel || (props.showTimer ? '思考完成' : '思考结束'))

function onToggle() {
  if (toggle.value) open.value = !open.value
}

const vars = computed(() => ({
  '--tl-font': `${props.fontSize}px`,
  '--tl-color': props.color,
  '--tl-glyph': props.glyphColor || props.color,
  '--tl-settle': `${props.settleDuration}ms`,
  '--tl-blur': `${props.settleBlur}px`,
  '--tl-shimmer': `${props.shimmerDuration}s`,
  '--tl-period': `${period.value}s`,
  '--tl-trough': String(trough.value),
}))

const ds = ref(0)
const timerRef = ref<HTMLElement>()
function fmt(d10: number) {
  return d10 < 600 ? `${(d10 / 10).toFixed(1)}s` : `${Math.floor(d10 / 600)}m ${((d10 % 600) / 10).toFixed(1)}s`
}
function spoken(d10: number) {
  return d10 < 600 ? `${(d10 / 10).toFixed(1)} 秒` : `${Math.floor(d10 / 600)} 分 ${((d10 % 600) / 10).toFixed(1)} 秒`
}
function paint(d10: number) {
  ds.value = d10
  if (timerRef.value) timerRef.value.textContent = fmt(d10)
}

let clock: ReturnType<typeof setInterval> | undefined
const startedAt = ref(0)
watch(
  () => [isWorking.value, props.elapsed, props.settleAfter] as const,
  () => {
    if (props.elapsed != null || !isWorking.value) {
      if (clock) {
        clearInterval(clock)
        clock = undefined
      }
      return
    }
    startedAt.value = performance.now()
    paint(0)
    if (clock) clearInterval(clock)
    clock = setInterval(() => {
      const d10 = Math.floor((performance.now() - startedAt.value) / 100)
      paint(d10)
      if (props.settleAfter > 0 && d10 >= Math.round(props.settleAfter * 10)) autoSettled.value = true
    }, 100)
  },
  { immediate: true }
)
onBeforeUnmount(() => clock && clearInterval(clock))

watch(
  () => props.elapsed,
  v => {
    if (v != null) paint(Math.round(v * 10))
  },
  { immediate: true }
)

const announce = ref(props.label)
watch(isWorking, w => {
  announce.value = w ? props.label : props.showTimer ? `${doneText.value} ${spoken(ds.value)}` : doneText.value
})
watch(
  () => props.label,
  l => {
    if (isWorking.value) announce.value = l
  }
)

const stackRef = ref<HTMLElement>()
const workRef = ref<HTMLElement>()
const doneRef = ref<HTMLElement>()
const prevWorking = ref(isWorking.value)
let ro: ResizeObserver | undefined
function place(glide: boolean) {
  const t = timerRef.value
  const stack = stackRef.value
  const active = isWorking.value ? workRef.value : doneRef.value
  if (!t || !stack || !active) return
  const shift = active.offsetWidth - stack.offsetWidth
  if (!glide) t.style.transition = 'none'
  t.style.transform = `translateX(${shift}px)`
  if (!glide) {
    void t.offsetWidth
    t.style.transition = ''
  }
}
watch(
  () => [isWorking.value, props.label, props.doneLabel, props.fontSize, props.showTimer] as const,
  () => {
    place(prevWorking.value !== isWorking.value)
    prevWorking.value = isWorking.value
  },
  { flush: 'post' }
)
onMounted(() => {
  place(false)
  ro = new ResizeObserver(() => place(false))
  if (workRef.value) ro.observe(workRef.value)
  if (doneRef.value) ro.observe(doneRef.value)
})
onBeforeUnmount(() => ro && ro.disconnect())
</script>

<style scoped>
.thought-line {
  --tl-ease-out: cubic-bezier(0.23, 1, 0.32, 1);
  --tl-ease-in-out: cubic-bezier(0.77, 0, 0.175, 1);
  --tl-font: 16px;
  --tl-color: currentColor;
  --tl-glyph: currentColor;
  --tl-settle: 350ms;
  --tl-blur: 2px;
  --tl-shimmer: 1.8s;
  --tl-period: 1.6s;
  --tl-trough: 0.55;
  --tl-done: 0.75;
  --tl-timer: 0.55;

  display: inline-flex;
  flex-direction: column;
  align-items: flex-start;
  color: var(--tl-color);
  font-family: inherit;
  font-size: var(--tl-font);
  font-weight: 500;
  line-height: 1.2;
}

.thought-line__head {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 0.3em;
  margin: 0;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  white-space: nowrap;
  outline: none;
  cursor: default;
}

.thought-line__head[data-toggle] {
  cursor: pointer;
  -webkit-tap-highlight-color: transparent;
}

.thought-line__glyph {
  display: inline-flex;
  flex: none;
  width: 1.1em;
  height: 1.1em;
  margin-right: 0.2em;
  color: var(--tl-glyph);
  opacity: var(--tl-done);
  transition: opacity var(--tl-settle) var(--tl-ease-out);
}

.thought-line[data-working] .thought-line__glyph {
  animation: thought-line-breath var(--tl-period) var(--tl-ease-in-out) infinite;
}

.thought-line__glyph svg {
  display: block;
  width: 100%;
  height: 100%;
}

.thought-line__dot {
  width: 0.5em;
  height: 0.5em;
  margin: auto;
  border-radius: 50%;
  background: currentColor;
}

.thought-line__label {
  display: inline-grid;
}

.thought-line__text {
  grid-area: 1 / 1;
  width: max-content;
  opacity: 0;
  filter: blur(var(--tl-blur));
  transition:
    opacity var(--tl-settle) var(--tl-ease-out),
    filter var(--tl-settle) var(--tl-ease-out);
}

.thought-line__text[data-active] {
  opacity: 1;
  filter: blur(0);
}

.thought-line__text--done[data-active] {
  opacity: var(--tl-done);
}

.thought-line__breath {
  display: inline-block;
}

.thought-line[data-working] .thought-line__breath:not([data-shimmer]) {
  animation: thought-line-breath var(--tl-period) var(--tl-ease-in-out) 0.14s infinite;
}

.thought-line[data-working] .thought-line__breath[data-shimmer] {
  background: linear-gradient(
    100deg,
    color-mix(in srgb, var(--tl-color) 50%, transparent) 30%,
    var(--tl-color) 50%,
    color-mix(in srgb, var(--tl-color) 50%, transparent) 70%
  );
  background-size: 250% 100%;
  background-position: 125% 0;
  -webkit-background-clip: text;
  background-clip: text;
  color: transparent;
  -webkit-text-fill-color: transparent;
  animation: thought-line-shimmer var(--tl-shimmer) linear infinite;
}

@keyframes thought-line-shimmer {
  to {
    background-position: -125% 0;
  }
}

@keyframes thought-line-breath {
  0%,
  100% {
    opacity: var(--tl-trough);
  }
  50% {
    opacity: 1;
  }
}

.thought-line__timer {
  font-variant-numeric: tabular-nums;
  opacity: var(--tl-timer);
  transition:
    opacity var(--tl-settle) ease,
    transform var(--tl-settle) var(--tl-ease-in-out);
}

.thought-line__timer[data-done] {
  opacity: var(--tl-done);
}

.thought-line__chevron {
  display: inline-flex;
  margin-left: 0.1em;
  opacity: 0;
  transition:
    opacity 200ms ease,
    transform 200ms var(--tl-ease-out);
}

.thought-line__chevron[data-on] {
  opacity: 0.55;
}

.thought-line[data-open] .thought-line__chevron {
  transform: rotate(180deg);
}

.thought-line__chevron svg {
  width: 1em;
  height: 1em;
  display: block;
}

.thought-line__sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip: rect(0 0 0 0);
  white-space: nowrap;
}

.thought-line__trace {
  display: grid;
  grid-template-rows: 0fr;
  width: 0;
  min-width: 100%;
  transition: grid-template-rows var(--tl-settle) var(--tl-ease-out);
}

.thought-line__trace[data-open] {
  grid-template-rows: 1fr;
}

.thought-line__fold {
  min-height: 0;
  overflow-x: visible;
  overflow-y: clip;
}

.thought-line__steps {
  display: flex;
  flex-direction: column;
  gap: 0.45em;
  width: max-content;
  padding: 0.6em 0 0.2em 1.6em;
  font-size: 0.875em;
  font-weight: 400;
  white-space: nowrap;
}

.thought-line__step {
  display: flex;
  align-items: center;
  gap: 0.5em;
  opacity: 1;
  transform: translateY(0);
  transition:
    opacity 200ms var(--tl-ease-out),
    transform 200ms var(--tl-ease-out);
}

@starting-style {
  .thought-line__step {
    opacity: 0;
    transform: translateY(-4px);
  }
}

.thought-line__mark {
  display: inline-grid;
  flex: none;
  place-items: center;
  width: 1em;
  height: 1em;
  opacity: 0.55;
}

.thought-line__mark svg {
  width: 1em;
  height: 1em;
  display: block;
}

.thought-line__pulse {
  display: block;
  width: 0.4em;
  height: 0.4em;
  border-radius: 50%;
  background: currentColor;
  animation: thought-line-pulse 1.6s var(--tl-ease-in-out) infinite;
}

@keyframes thought-line-pulse {
  0%,
  100% {
    opacity: 0.55;
  }
  50% {
    opacity: 1;
  }
}

.thought-line__step-text {
  transition: opacity var(--tl-settle) ease;
}

.thought-line__step[data-done] .thought-line__step-text {
  opacity: 0.55;
}

@media (prefers-reduced-motion: reduce) {
  .thought-line__text {
    filter: none !important;
    transition: opacity var(--tl-settle) ease;
  }
  .thought-line__timer {
    transition: opacity var(--tl-settle) ease;
  }
  .thought-line__step {
    transform: none !important;
    transition: opacity 200ms ease;
  }
  .thought-line__pulse {
    animation-duration: 2.4s;
  }
}
</style>
