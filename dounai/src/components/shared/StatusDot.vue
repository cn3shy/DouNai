<script setup lang="ts">
withDefaults(defineProps<{ tone: 'pending' | 'done' | 'failed'; label?: string }>(), {
  label: '',
});
</script>

<template>
  <span class="dn-status">
    <span class="dn-dot" :class="'dn-dot--' + tone" aria-hidden="true"></span>
    <span v-if="label !== ''" class="dn-status-label">{{ label }}</span>
  </span>
</template>

<style scoped>
.dn-status {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
}

.dn-status-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
