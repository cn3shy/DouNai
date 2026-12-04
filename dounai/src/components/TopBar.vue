<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { effectiveTheme, initTheme, toggleTheme, type Theme } from '../theme';
import type { ModelOption } from '../api';

const props = defineProps<{ model: string; models: ModelOption[] }>();
defineEmits<{ menu: []; selectModel: [alias: string] }>();

const theme = ref<Theme>('auto');
const pickerOpen = ref(false);

const currentLabel = computed(() => {
  const found = props.models.find((m) => m.alias === props.model);
  return found?.label ?? (props.model === '' ? '豆奶' : props.model);
});

function onPick(): void {
  pickerOpen.value = false;
}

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
    <div class="model-picker" :class="{ open: pickerOpen }">
      <button
        v-if="models.length > 1"
        class="model-chip"
        :title="'当前模型：' + currentLabel"
        @click="pickerOpen = !pickerOpen"
      >
        <img src="/icon.jpg" alt="" />
        <span>{{ currentLabel }}</span>
        <svg class="chev" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M6 9l6 6 6-6" />
        </svg>
      </button>
      <div v-else class="model-chip" title="当前模型">
        <img src="/icon.jpg" alt="" />
        <span>{{ currentLabel }}</span>
      </div>
      <Teleport to="body">
        <div v-if="pickerOpen" class="model-menu-backdrop" @click="pickerOpen = false"></div>
        <div v-if="pickerOpen" class="model-menu">
          <button
            v-for="m in models"
            :key="m.alias"
            class="model-option"
            :class="{ active: m.alias === model }"
            @click="onPick(); $emit('selectModel', m.alias)"
          >
            <span :title="m.label">{{ m.label }}</span>
            <svg v-if="m.alias === model" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
              <path d="M20 6L9 17l-5-5" />
            </svg>
          </button>
        </div>
      </Teleport>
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

<style scoped>
.model-picker {
  position: relative;
  display: flex;
  justify-content: center;
  flex: 1;
  min-width: 0;
}

.model-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: none;
  background: transparent;
  color: var(--text-1, inherit);
  font: inherit;
  font-size: 14px;
  font-weight: 600;
  cursor: pointer;
  padding: 4px 8px;
  border-radius: 8px;
}

.model-chip img {
  width: 20px;
  height: 20px;
  border-radius: 50%;
}

.model-chip .chev {
  width: 14px;
  height: 14px;
  opacity: 0.6;
}

.model-menu-backdrop {
  position: fixed;
  inset: 0;
  z-index: 60;
}

.model-menu {
  position: absolute;
  top: calc(100% + 4px);
  left: 50%;
  transform: translateX(-50%);
  background: var(--bg-2, #fff);
  border: 1px solid var(--line-1, rgba(0, 0, 0, 0.08));
  border-radius: 12px;
  box-shadow: 0 8px 28px rgba(0, 0, 0, 0.14);
  min-width: 180px;
  max-width: min(360px, 92vw);
  padding: 4px;
  z-index: 61;
  display: flex;
  flex-direction: column;
}

.model-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
  border: none;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: 13px;
  padding: 8px 10px;
  border-radius: 8px;
  cursor: pointer;
  text-align: left;
}

.model-option span {
  min-width: 0;
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.model-option:hover {
  background: var(--bg-hover, rgba(0, 0, 0, 0.05));
}

.model-option.active {
  font-weight: 600;
}

.model-option svg {
  width: 14px;
  height: 14px;
  flex: none;
}
</style>
