<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, useId, watch } from 'vue';

const props = withDefaults(
  defineProps<{
    open: boolean;
    title: string;
    body?: string;
    confirmLabel?: string;
    cancelLabel?: string;
    danger?: boolean;
  }>(),
  {
    body: '',
    confirmLabel: '确认',
    cancelLabel: '取消',
    danger: false,
  },
);

const emit = defineEmits<{ confirm: []; cancel: [] }>();

const titleId = useId();
const cancelButton = ref<HTMLButtonElement | null>(null);
const confirmButton = ref<HTMLButtonElement | null>(null);
let previousFocus: HTMLElement | null = null;

function cancel(): void {
  emit('cancel');
}

function confirm(): void {
  emit('confirm');
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    cancel();
    return;
  }
  if (event.key !== 'Tab') return;
  const first = cancelButton.value;
  const last = confirmButton.value;
  if (first === null || last === null) return;
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault();
    last.focus();
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault();
    first.focus();
  }
}

watch(
  () => props.open,
  (open) => {
    if (open) {
      previousFocus = document.activeElement as HTMLElement | null;
      document.addEventListener('keydown', onKeydown);
      void nextTick(() => cancelButton.value?.focus());
    } else {
      document.removeEventListener('keydown', onKeydown);
      if (previousFocus && document.contains(previousFocus)) previousFocus.focus();
      previousFocus = null;
    }
  },
);

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown);
});
</script>

<template>
  <Teleport to="body">
    <div v-if="open" class="dn-confirm" role="presentation">
      <button class="dn-confirm-backdrop" type="button" aria-label="取消" @click="cancel"></button>
      <div class="dn-confirm-card" role="dialog" aria-modal="true" :aria-labelledby="titleId">
        <h2 :id="titleId" class="dn-confirm-title">{{ title }}</h2>
        <p v-if="body !== ''" class="dn-confirm-body">{{ body }}</p>
        <div class="dn-confirm-actions">
          <button ref="cancelButton" type="button" class="dn-btn dn-btn--ghost" @click="cancel">
            {{ cancelLabel }}
          </button>
          <button
            ref="confirmButton"
            type="button"
            class="dn-btn"
            :class="danger ? 'dn-btn--danger' : 'dn-btn--primary'"
            @click="confirm"
          >
            {{ confirmLabel }}
          </button>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<style scoped>
.dn-confirm {
  position: fixed;
  inset: 0;
  z-index: 140;
  display: grid;
  place-items: center;
  padding: 24px;
}

.dn-confirm-backdrop {
  position: absolute;
  inset: 0;
  border: 0;
  background: var(--dn-overlay);
  cursor: default;
}

.dn-confirm-card {
  position: relative;
  z-index: 1;
  width: min(400px, 92vw);
  padding: 20px;
  border: 1px solid var(--dn-line);
  border-radius: var(--dn-r-lg);
  background: var(--dn-panel-bg);
  box-shadow: var(--dn-shadow-popover);
}

.dn-confirm-title {
  font-size: var(--dn-text-h2);
  line-height: var(--dn-lh-h2);
}

.dn-confirm-body {
  margin-top: 8px;
  color: var(--dn-text-2);
  font-size: var(--dn-text-small);
  line-height: var(--dn-lh-small);
  white-space: pre-wrap;
}

.dn-confirm-actions {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin-top: 18px;
}
</style>
