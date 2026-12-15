<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import Lightbox from '../shared/Lightbox.vue';
import Message from './Message.vue';
import { MAX_RETRIES } from '../../store';
import type { CurrentUser } from '../../api';
import type { ChatMessage } from '../../types';

const props = defineProps<{ messages: ChatMessage[]; streaming: boolean; sender: CurrentUser | null }>();

const emit = defineEmits<{
  regenerate: [];
  'at-bottom-change': [atBottom: boolean];
}>();

const listEl = ref<HTMLElement | null>(null);
const innerEl = ref<HTMLElement | null>(null);
const stickToBottom = ref(true);
const lightboxSrc = ref<string | null>(null);
let resizeObserver: ResizeObserver | null = null;

const retryBlocked = computed(() => {
  for (let i = props.messages.length - 1; i >= 0; i -= 1) {
    const message = props.messages[i];
    if (message?.role === 'user') return (message.retries ?? 0) >= MAX_RETRIES;
  }
  return false;
});

function nearBottom(): boolean {
  const el = listEl.value;
  if (el === null) return true;
  return el.scrollHeight - el.scrollTop - el.clientHeight < 140;
}

function onScroll(): void {
  const atBottom = nearBottom();
  stickToBottom.value = atBottom;
  emit('at-bottom-change', atBottom);
}

function scrollToBottom(): void {
  const el = listEl.value;
  if (el === null) return;
  el.scrollTop = el.scrollHeight;
  stickToBottom.value = true;
  emit('at-bottom-change', true);
}

function openImage(src: string): void {
  lightboxSrc.value = src;
}

function scrollToBottomSoon(): void {
  void nextTick(() => {
    scrollToBottom();
    requestAnimationFrame(scrollToBottom);
  });
}

onMounted(() => {
  scrollToBottomSoon();
  // 自托管字体加载完成后行高会变，补一次贴底，避免首屏停在中途
  void document.fonts?.ready.then(() => {
    if (stickToBottom.value) scrollToBottom();
  });
  // 内容高度变化（字体、Markdown、图片）时，只要仍贴底就继续跟着
  if (typeof ResizeObserver !== 'undefined' && innerEl.value !== null) {
    resizeObserver = new ResizeObserver(() => {
      if (stickToBottom.value) scrollToBottom();
    });
    resizeObserver.observe(innerEl.value);
  }
});

onBeforeUnmount(() => {
  resizeObserver?.disconnect();
});

watch(
  () => props.messages,
  () => {
    stickToBottom.value = true;
    scrollToBottomSoon();
  },
);

watch(
  () => props.messages.map((message) => `${message.content ?? ''}\u0000${message.reasoning ?? ''}`).join('\u0001'),
  () => {
    if (stickToBottom.value) void nextTick(scrollToBottom);
  },
);

defineExpose({ scrollToBottom });
</script>

<template>
  <section ref="listEl" class="dn-conversation" @scroll="onScroll">
    <div ref="innerEl" class="dn-conversation-inner">
      <Message
        v-for="(message, index) in messages"
        :key="index"
        :message="message"
        :is-last-assistant="index === messages.length - 1 && message.role === 'assistant'"
        :is-streaming="streaming && index === messages.length - 1 && message.role === 'assistant' && !message.error"
        :retry-blocked="retryBlocked"
        :sender="sender"
        @regenerate="emit('regenerate')"
        @open-image="openImage"
      />
    </div>
  </section>
  <Lightbox :src="lightboxSrc" alt="消息图片" @close="lightboxSrc = null" />
</template>
