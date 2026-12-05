<script setup lang="ts">
withDefaults(defineProps<{ size?: number; label?: string }>(), {
  size: 28,
  label: '',
});
</script>

<template>
  <img
    :src="'/icon.jpg'"
    :width="size"
    :height="size"
    :alt="label"
    :aria-hidden="label === '' ? 'true' : undefined"
    class="dn-brand-mark"
  />
</template>

<style scoped>
.dn-brand-mark {
  display: block;
  flex: 0 0 auto;
  border-radius: 50%;
  object-fit: cover;
}
</style>
