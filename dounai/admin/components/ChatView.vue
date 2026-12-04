<script setup lang="ts">
import { ref, watch } from 'vue';
import { renderMarkdown } from '../markdown';
import { blacklistThread } from '../store';
import type { ThreadDetail } from '../types';

const props = defineProps<{ detail: ThreadDetail }>();

const blacklisted = ref(props.detail.thread.blacklisted);

watch(
  () => props.detail.thread.blacklisted,
  (value) => {
    blacklisted.value = value;
  },
);

function openImage(url: string): void {
  window.open(url, '_blank', 'noopener');
}

async function toggleBlacklist(): Promise<void> {
  const next = !blacklisted.value;
  if (next && !confirm(`拉黑会话「${props.detail.thread.title || '无标题'}」？\n拉黑后该会话的新请求会被直接拒绝（403），随时可解除。`)) {
    return;
  }
  try {
    await blacklistThread(props.detail.thread.id, next);
  } catch {
    alert(next ? '拉黑失败，请刷新页面后重试' : '解除拉黑失败，请刷新页面后重试');
  }
}

function senderLabel(m: ThreadDetail['messages'][number]): string {
  if (m.role === 'user') return `调用方 · ${props.detail.thread.sourceClient || '未知来源'}`;
  if (m.role === 'assistant') return m.via !== '' ? `AI · ${m.via}` : 'AI';
  return 'System';
}
</script>

<template>
  <div class="chat">
    <header class="chat-head">
      <div>
        <div class="chat-title">
          {{ detail.thread.title || '（无标题）' }}
          <span v-if="blacklisted" class="tag blacklisted-tag">已拉黑</span>
        </div>
        <div class="chat-sub">
          <span class="tag source" :title="detail.thread.sourceUa">
            {{ detail.thread.sourceClient || '未知来源' }}
          </span>
          <span class="tag ip">{{ detail.thread.sourceIp }}</span>
          <span class="tag">{{ detail.thread.protocol }}</span>
          <span v-if="detail.thread.model" class="tag">{{ detail.thread.model }}</span>
        </div>
      </div>
      <button class="ghost-btn small ban-btn" :class="{ on: blacklisted }" @click="toggleBlacklist">
        {{ blacklisted ? '解除拉黑' : '拉黑会话' }}
      </button>
    </header>

    <div class="messages">
      <div v-if="detail.messages.length === 0" class="empty-hint">这个会话还没有消息</div>
      <div
        v-for="m in detail.messages"
        :key="m.id"
        class="msg"
        :class="[m.role, m.source]"
      >
        <div class="msg-meta">
          <span class="msg-sender">{{ senderLabel(m) }}</span>
          <span class="msg-time">{{ new Date(m.createdAt).toLocaleTimeString() }}</span>
        </div>
        <div v-if="m.images?.length" class="msg-images">
          <img
            v-for="(url, index) in m.images"
            :key="index"
            :src="url"
            alt="用户图片"
            loading="lazy"
            @click="openImage(url)"
          />
        </div>
        <div class="msg-body" v-html="renderMarkdown(m.content)"></div>
      </div>
    </div>
  </div>
</template>
