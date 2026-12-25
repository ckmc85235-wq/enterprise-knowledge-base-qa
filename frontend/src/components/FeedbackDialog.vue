<template>
  <el-dialog v-model="visible" title="请告诉我们哪里不满意（可选）" width="460px" :close-on-click-modal="false">
    <el-radio-group v-model="reason" class="reasons">
      <el-radio v-for="r in REASONS" :key="r.value" :value="r.value" class="reason-item">
        {{ r.label }}
      </el-radio>
    </el-radio-group>
    <el-input
      v-model="note"
      type="textarea"
      :rows="3"
      maxlength="200"
      show-word-limit
      placeholder="补充说明（选填），例如：答案把两个条款搞混了"
      style="margin-top: 12px"
    />
    <template #footer>
      <el-button @click="skip">直接提交</el-button>
      <el-button type="primary" @click="submit">提交</el-button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
import { ref } from 'vue'

const REASONS = [
  { value: 'WRONG_ANSWER', label: '答非所问' },
  { value: 'WRONG_CONTENT', label: '内容错误' },
  { value: 'OUTDATED', label: '信息过时' },
  { value: 'BAD_CITATION', label: '引用不相关' },
  { value: 'NOT_FOUND', label: '没找到相关信息' },
  { value: 'OTHER', label: '其他' },
]

const visible = ref(false)
const reason = ref('')
const note = ref('')
let resolveFn: ((v: { reason?: string; note?: string } | null) => void) | null = null

function open(): Promise<{ reason?: string; note?: string } | null> {
  reason.value = ''
  note.value = ''
  visible.value = true
  return new Promise((resolve) => {
    resolveFn = resolve
  })
}

function done(v: { reason?: string; note?: string } | null) {
  visible.value = false
  const fn = resolveFn
  resolveFn = null
  if (fn) fn(v)
}

function submit() {
  const r = reason.value || undefined
  const n = note.value.trim() || undefined
  done(r || n ? { reason: r, note: n } : null)
}

function skip() {
  done(null)
}

defineExpose({ open })
</script>

<style scoped>
.reasons {
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.reason-item {
  height: 30px;
}
</style>