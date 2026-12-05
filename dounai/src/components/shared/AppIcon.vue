<script setup lang="ts">
import { computed } from 'vue';
import { ICONS, type IconName, type IconSpec } from './icons';

const props = withDefaults(
  defineProps<{ name: IconName; size?: number; strokeWidth?: number; label?: string }>(),
  { size: 20, strokeWidth: 1.5, label: '' },
);

const spec = computed<IconSpec>(() => ICONS[props.name] ?? { paths: [] });
</script>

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
    :aria-hidden="label === '' ? 'true' : undefined"
    :role="label === '' ? undefined : 'img'"
    :aria-label="label === '' ? undefined : label"
  >
    <path v-for="(d, index) in spec.paths ?? []" :key="'p' + index" :d="d" />
    <circle v-for="(c, index) in spec.circles ?? []" :key="'c' + index" v-bind="c" />
    <rect v-for="(r, index) in spec.rects ?? []" :key="'r' + index" v-bind="r" />
  </svg>
</template>
