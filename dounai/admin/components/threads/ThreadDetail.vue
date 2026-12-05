<script setup lang="ts">
import { computed, ref } from 'vue';
import AppIcon from '../../../src/components/shared/AppIcon.vue';
import ConfirmDialog from '../../../src/components/shared/ConfirmDialog.vue';
import Lightbox from '../../../src/components/shared/Lightbox.vue';
import { formatDateTime } from '../../../src/utils/format';
import { renderMarkdown } from '../../markdown';
import { assistantAttribution, vendorByJobId } from '../../utils/threads';
import type { ThreadDetail, ThreadRequest } from '../../types';
import RequestLedger from './RequestLedger.vue';

const props = defineProps<{ detail: ThreadDetail }>();

const emit = defineEmits<{
  delete: [];
  'toggle-blacklist': [next: boolean];
  back: [];
}>();

const lightboxSrc = ref<string | null>(null);
const confirmState = ref<{ title: string; body: string; label: string; action: () => void } | null>(null);

const vendor = computed(() => vendorByJobId(props.detail.requests as ThreadRequest[]));

function senderLabel(message: ThreadDetail['messages'][number]): string {
  if (message.role === 'user') return `调用方 · ${props.detail.thread.sourceClient || '未知来源'}`;
  if (message.role === 'assistant') return assistantAttribution(message, vendor.value);
  return '系统';
}

function askDelete(): void {
  confirmState.value = {
    title: '删除这个会话？',
    body: '消息与请求记录一并删除，不可恢复。',
    label: '删除会话',
    action: () => emit('delete'),
  };
}

function askBlacklist(): void {
  const next = !props.detail.thread.blacklisted;
  confirmState.value = {
    title: next ? '拉黑这个会话？' : '解除拉黑这个会话？',
    body: next
      ? '拉黑后该会话的新请求会被直接拒绝（403），随时可以解除。'
      : '解除后该会话会重新接受请求。',
    label: next ? '拉黑会话' : '解除拉黑',
    action: () => emit('toggle-blacklist', next),
  };
}

function runConfirm(): void {
  const state = confirmState.value;
  confirmState.value = null;
  state?.action();
}
</script>

<template>
  <section class="dn-thread-detail">
    <header class="dn-thread-detail-head">
      <button class="dn-btn dn-btn--icon dn-thread-back" type="button" title="返回会话列表" aria-label="返回会话列表" @click="emit('back')">
        <AppIcon name="arrow-left" :size="18" />
      </button>
      <div class="dn-thread-heading">
        <h2>{{ detail.thread.title || '（无标题）' }}</h2>
        <div class="dn-thread-tags">
          <span class="dn-tag">{{ detail.thread.sourceClient || '未知来源' }}</span>
          <span class="dn-tag">{{ detail.thread.sourceIp }}</span>
          <span class="dn-tag">{{ detail.thread.protocol }}</span>
          <span v-if="detail.thread.model" class="dn-tag">{{ detail.thread.model }}</span>
          <span v-if="detail.thread.blacklisted" class="dn-tag dn-tag--danger">已拉黑</span>
        </div>
      </div>
      <div class="dn-thread-actions">
        <button class="dn-btn dn-btn--sm" type="button" @click="askBlacklist">
          <AppIcon name="ban" :size="14" />
          {{ detail.thread.blacklisted ? '解除拉黑' : '拉黑会话' }}
        </button>
        <button class="dn-btn dn-btn--danger dn-btn--sm" type="button" @click="askDelete">
          <AppIcon name="trash" :size="14" />
          删除
        </button>
      </div>
    </header>

    <div class="dn-thread-transcript">
      <div v-if="detail.messages.length === 0" class="dn-empty">这个会话还没有消息</div>

      <article
        v-for="message in detail.messages"
        :key="message.id"
        class="dn-thread-msg"
        :class="message.role"
      >
        <div class="dn-thread-msg-meta">
          <span>{{ senderLabel(message) }}</span>
          <span>{{ formatDateTime(message.createdAt) }}</span>
        </div>

        <div v-if="message.images?.length" class="dn-thread-images">
          <button
            v-for="(src, index) in message.images"
            :key="index"
            class="dn-thread-image"
            type="button"
            aria-label="查看图片"
            @click="lightboxSrc = src"
          >
            <img :src="src" alt="用户图片" loading="lazy" />
          </button>
        </div>

        <div class="dn-md" v-html="renderMarkdown(message.content)"></div>
      </article>
    </div>

    <RequestLedger :requests="detail.requests" />

    <Lightbox :src="lightboxSrc" alt="会话图片" @close="lightboxSrc = null" />

    <ConfirmDialog
      :open="confirmState !== null"
      :title="confirmState?.title ?? ''"
      :body="confirmState?.body ?? ''"
      :confirm-label="confirmState?.label ?? '确认'"
      :danger="true"
      @confirm="runConfirm"
      @cancel="confirmState = null"
    />
  </section>
</template>
