<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import BrandMark from '../shared/BrandMark.vue';
import AppIcon from '../shared/AppIcon.vue';
import type { ModelOption } from '../../api';

const props = defineProps<{ model: string; models: ModelOption[] }>();
const emit = defineEmits<{ select: [alias: string] }>();

const open = ref(false);
const focusedIndex = ref(0);
const root = ref<HTMLElement | null>(null);

const canChoose = computed(() => props.models.length > 1);
const currentIndex = computed(() => {
  const index = props.models.findIndex((item) => item.alias === props.model);
  return index >= 0 ? index : 0;
});
const currentLabel = computed(() => {
  const found = props.models.find((item) => item.alias === props.model);
  return found?.label || (props.model === '' ? '豆奶' : props.model);
});

function toggle(): void {
  if (!canChoose.value) return;
  open.value = !open.value;
  if (open.value) focusedIndex.value = currentIndex.value;
}

function pick(alias: string): void {
  open.value = false;
  emit('select', alias);
}

function onKeydown(event: KeyboardEvent): void {
  if (!canChoose.value) return;
  if (event.key === 'Escape') {
    open.value = false;
    return;
  }
  if (!open.value) {
    if (event.key === 'ArrowDown' || event.key === 'Enter') {
      event.preventDefault();
      open.value = true;
      focusedIndex.value = currentIndex.value;
    }
    return;
  }
  if (event.key === 'ArrowDown') {
    event.preventDefault();
    focusedIndex.value = (focusedIndex.value + 1) % props.models.length;
  } else if (event.key === 'ArrowUp') {
    event.preventDefault();
    focusedIndex.value = (focusedIndex.value - 1 + props.models.length) % props.models.length;
  } else if (event.key === 'Enter') {
    event.preventDefault();
    const item = props.models[focusedIndex.value];
    if (item) pick(item.alias);
  }
}

function onDocumentClick(event: MouseEvent): void {
  if (!open.value) return;
  if (root.value && !root.value.contains(event.target as Node)) open.value = false;
}

function onFocusOut(event: FocusEvent): void {
  if (!open.value) return;
  const next = event.relatedTarget as Node | null;
  if (root.value && (next === null || !root.value.contains(next))) open.value = false;
}

onMounted(() => document.addEventListener('click', onDocumentClick));
onBeforeUnmount(() => document.removeEventListener('click', onDocumentClick));
</script>

<template>
  <div ref="root" class="dn-model-picker" @keydown="onKeydown" @focusout="onFocusOut">
    <button
      v-if="canChoose"
      class="dn-model-chip"
      :class="{ open }"
      type="button"
      title="选择模型"
      aria-haspopup="listbox"
      :aria-expanded="open"
      @click="toggle"
    >
      <BrandMark :size="18" />
      <span class="dn-model-chip-label">{{ currentLabel }}</span>
      <AppIcon name="chevron-down" :size="13" />
    </button>
    <div v-else class="dn-model-chip dn-model-chip-static" title="当前模型">
      <BrandMark :size="18" />
      <span class="dn-model-chip-label">{{ currentLabel }}</span>
    </div>

    <div v-if="open" class="dn-model-menu" role="listbox" aria-label="选择模型">
      <button
        v-for="(item, index) in models"
        :key="item.alias"
        class="dn-model-option"
        :class="{ active: item.alias === model, focused: index === focusedIndex }"
        type="button"
        role="option"
        tabindex="-1"
        :aria-selected="item.alias === model"
        @click="pick(item.alias)"
        @mouseenter="focusedIndex = index"
      >
        <span>{{ item.label || item.alias }}</span>
        <AppIcon v-if="item.alias === model" name="check" :size="14" />
      </button>
    </div>
  </div>
</template>
