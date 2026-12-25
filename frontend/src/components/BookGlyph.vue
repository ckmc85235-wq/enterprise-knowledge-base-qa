<template>
  <svg
    :width="size"
    :height="size"
    viewBox="0 0 24 24"
    fill="none"
    stroke="currentColor"
    :stroke-width="strokeWidth"
    stroke-linecap="round"
    stroke-linejoin="round"
    aria-hidden="true"
  >
    <path d="M12 7.2c-1.5-1.2-3.4-1.9-5.6-1.9H4.6v12.2h1.8c2.2 0 4.1.7 5.6 1.9 1.5-1.2 3.4-1.9 5.6-1.9h1.8V5.3h-1.8c-2.2 0-4.1.7-5.6 1.9z" />
    <path d="M12 7.2v12.2" />
  </svg>
</template>

<script setup lang="ts">
withDefaults(defineProps<{ size?: number; strokeWidth?: number }>(), {
  size: 16,
  strokeWidth: 1.7,
})
</script>
