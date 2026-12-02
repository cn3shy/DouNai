<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { effectiveTheme, initTheme, toggleTheme, type Theme } from '../theme';

defineProps<{ model: string }>();
defineEmits<{ menu: [] }>();

const theme = ref<Theme>('auto');

function onToggle(): void {
  theme.value = toggleTheme(theme.value);
}

function onSystemChange(): void {
  // auto 模式下系统切换时刷新图标
  theme.value = initTheme();
}

onMounted(() => {
  theme.value = initTheme();
  window.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', onSystemChange);
});

onBeforeUnmount(() => {
  window.matchMedia('(prefers-color-scheme: dark)').removeEventListener('change', onSystemChange);
});
</script>

<template>
  <header class="topbar">
    <button class="icon-btn menu-btn" title="菜单" @click="$emit('menu')">
      <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round">
        <path d="M3 6h18M3 12h18M3 18h18" />
      </svg>
    </button>
    <div class="model-chip" title="当前模型">
      <img src="/icon.jpg" alt="" />
      <span>{{ model }}</span>
    </div>
    <button
      class="icon-btn"
      :title="effectiveTheme(theme) === 'dark' ? '切换到浅色' : '切换到深色'"
      @click="onToggle"
    >
      <svg v-if="effectiveTheme(theme) === 'dark'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <circle cx="12" cy="12" r="4" />
        <path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41" />
      </svg>
      <svg v-else viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
        <path d="M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z" />
      </svg>
    </button>
  </header>
</template>
