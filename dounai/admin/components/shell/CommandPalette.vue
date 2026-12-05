<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue';
import AppIcon from '../../../src/components/shared/AppIcon.vue';
import { PAGE_RESULTS, matchThreads } from '../../utils/command';
import type { AdminView, ThreadSummary } from '../../types';

const props = defineProps<{ open: boolean; threads: ThreadSummary[] }>();
const emit = defineEmits<{
  close: [];
  navigate: [view: AdminView];
  'open-thread': [id: string];
}>();

const query = ref('');
const activeIndex = ref(0);
const input = ref<HTMLInputElement | null>(null);
let previousFocus: HTMLElement | null = null;

const pageItems = computed(() => {
  const keyword = query.value.trim().toLowerCase();
  if (keyword === '') return PAGE_RESULTS;
  return PAGE_RESULTS.filter((item) => item.label.toLowerCase().includes(keyword));
});

const threadItems = computed(() => matchThreads(props.threads, query.value, 8));
const total = computed(() => pageItems.value.length + threadItems.value.length);

function close(): void {
  emit('close');
}

function choosePage(view: AdminView): void {
  emit('navigate', view);
  close();
}

function chooseThread(id: string): void {
  emit('open-thread', id);
  close();
}

function clamp(): void {
  if (activeIndex.value >= total.value) activeIndex.value = Math.max(0, total.value - 1);
}

function onInput(): void {
  activeIndex.value = 0;
  clamp();
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    close();
    return;
  }
  if (event.key === 'ArrowDown') {
    event.preventDefault();
    if (total.value > 0) activeIndex.value = (activeIndex.value + 1) % total.value;
    return;
  }
  if (event.key === 'ArrowUp') {
    event.preventDefault();
    if (total.value > 0) activeIndex.value = (activeIndex.value - 1 + total.value) % total.value;
    return;
  }
  if (event.key === 'Enter') {
    event.preventDefault();
    if (activeIndex.value < pageItems.value.length) {
      const page = pageItems.value[activeIndex.value];
      if (page) choosePage(page.view);
    } else {
      const thread = threadItems.value[activeIndex.value - pageItems.value.length];
      if (thread) chooseThread(thread.id);
    }
  }
}

function restoreFocus(): void {
  if (previousFocus && document.contains(previousFocus)) previousFocus.focus();
  previousFocus = null;
}

watch(
  () => props.open,
  (open) => {
    if (open) {
      previousFocus = document.activeElement as HTMLElement | null;
      query.value = '';
      activeIndex.value = 0;
      document.addEventListener('keydown', onGlobalKeydown);
      void nextTick(() => input.value?.focus());
    } else {
      document.removeEventListener('keydown', onGlobalKeydown);
      restoreFocus();
    }
  },
);

function onGlobalKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') close();
}

onBeforeUnmount(() => document.removeEventListener('keydown', onGlobalKeydown));
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="dn-palette" @click.self="close">
      <div class="dn-palette-card" role="dialog" aria-modal="true" aria-label="搜索">
        <input
          ref="input"
          v-model="query"
          class="dn-palette-input"
          type="text"
          placeholder="跳到页面或搜索会话…"
          aria-label="搜索页面或会话"
          @input="onInput"
          @keydown="onKeydown"
        />

        <div class="dn-palette-list">
          <template v-if="pageItems.length > 0">
            <div class="dn-palette-group">页面</div>
            <button
              v-for="(item, index) in pageItems"
              :key="item.view"
              class="dn-palette-item"
              :class="{ active: index === activeIndex }"
              type="button"
              @click="choosePage(item.view)"
            >
              <AppIcon name="chevron-right" :size="14" />
              <span>{{ item.label }}</span>
            </button>
          </template>

          <template v-if="threadItems.length > 0">
            <div class="dn-palette-group">会话</div>
            <button
              v-for="(thread, index) in threadItems"
              :key="thread.id"
              class="dn-palette-item"
              :class="{ active: pageItems.length + index === activeIndex }"
              type="button"
              @click="chooseThread(thread.id)"
            >
              <AppIcon name="list" :size="14" />
              <span>{{ thread.title || '（无标题）' }}</span>
            </button>
          </template>

          <div v-if="total === 0" class="dn-palette-empty">没有匹配的页面或会话</div>
        </div>

        <div class="dn-palette-foot">
          <span>↑↓ 移动</span>
          <span>Enter 打开</span>
          <span>Esc 关闭</span>
        </div>
      </div>
    </div>
  </Teleport>
</template>
