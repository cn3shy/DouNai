<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref, watch } from 'vue';
import AppIcon from './AppIcon.vue';

const props = withDefaults(defineProps<{ src: string | null; alt?: string }>(), {
  alt: '图片',
});

const emit = defineEmits<{ close: [] }>();

const closeButton = ref<HTMLButtonElement | null>(null);
let previousFocus: HTMLElement | null = null;

function restoreFocus(): void {
  if (previousFocus && document.contains(previousFocus)) previousFocus.focus();
  previousFocus = null;
}

function close(): void {
  emit('close');
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Escape') {
    event.preventDefault();
    close();
  }
  if (event.key === 'Tab') {
    event.preventDefault();
    closeButton.value?.focus();
  }
}

watch(
  () => props.src,
  (src) => {
    if (src !== null) {
      previousFocus = document.activeElement as HTMLElement | null;
      document.addEventListener('keydown', onKeydown);
      void nextTick(() => closeButton.value?.focus());
    } else {
      document.removeEventListener('keydown', onKeydown);
      restoreFocus();
    }
  },
);

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown);
});
</script>

<template>
  <Teleport to="body">
    <div v-if="src !== null" class="dn-lightbox" role="dialog" aria-modal="true" aria-label="查看图片">
      <button ref="closeButton" class="dn-lightbox-close" type="button" aria-label="关闭图片" @click="close">
        <AppIcon name="close" :size="20" />
      </button>
      <img class="dn-lightbox-img" :src="src" :alt="alt" @click.stop />
      <button class="dn-lightbox-backdrop" type="button" aria-label="关闭图片" @click="close"></button>
    </div>
  </Teleport>
</template>

<style scoped>
.dn-lightbox {
  position: fixed;
  inset: 0;
  z-index: 150;
  display: grid;
  place-items: center;
  padding: 24px;
  background: var(--dn-overlay);
}

.dn-lightbox-backdrop {
  position: absolute;
  inset: 0;
  z-index: 0;
  border: 0;
  background: transparent;
  cursor: zoom-out;
}

.dn-lightbox-img {
  position: relative;
  z-index: 1;
  max-width: min(92vw, 1200px);
  max-height: 86vh;
  border-radius: var(--dn-r-md);
  background: var(--dn-panel-bg);
  object-fit: contain;
}

.dn-lightbox-close {
  position: absolute;
  top: 16px;
  right: 16px;
  z-index: 2;
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border: 1px solid var(--dn-line-strong);
  border-radius: 50%;
  background: var(--dn-panel-bg);
  color: var(--dn-text-1);
  cursor: pointer;
}
</style>
