<script setup lang="ts">
import { ref } from 'vue';
import { fetchRequestDetail } from '../store';
import type { RequestDetail, ThreadRequest } from '../types';

defineProps<{ requests: ThreadRequest[] }>();

const STATUS_LABELS: Record<string, string> = {
  pending: '进行中',
  completed: '已完成',
  failed: '失败',
  replied: '已回复（旧）',
  timeout: '超时（旧）',
  cancelled: '已取消（旧）',
  superseded: '被替代（旧）',
  dropped: '已丢弃（旧）',
};

const expandedId = ref<string | null>(null);
const detail = ref<RequestDetail | null>(null);
const loading = ref(false);
const error = ref('');

function statusLabel(value: string): string {
  return STATUS_LABELS[value] ?? value;
}

function formatTime(ts: number): string {
  return new Date(ts).toLocaleString();
}

function formatJson(raw: string): string {
  if (!raw) return '';
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}

async function toggle(id: string): Promise<void> {
  if (expandedId.value === id) {
    expandedId.value = null;
    detail.value = null;
    error.value = '';
    return;
  }
  expandedId.value = id;
  detail.value = null;
  error.value = '';
  loading.value = true;
  try {
    detail.value = await fetchRequestDetail(id);
  } catch {
    error.value = '详情加载失败';
  } finally {
    loading.value = false;
  }
}
</script>

<template>
  <section class="request-timeline">
    <header class="timeline-head">
      <h3>请求记录</h3>
      <span class="muted">{{ requests.length }} 条</span>
    </header>

    <div v-if="requests.length === 0" class="empty-hint">这个会话还没有请求记录</div>

    <div
      v-for="r in requests"
      :key="r.id"
      class="timeline-item"
      :class="{ open: expandedId === r.id }"
    >
      <div class="timeline-summary" role="button" tabindex="0" @click="toggle(r.id)" @keydown.enter.prevent="toggle(r.id)">
        <span class="timeline-status" :class="'st-' + r.status">{{ statusLabel(r.status) }}</span>
        <span class="timeline-model">{{ r.model || '—' }}</span>
        <span class="timeline-via">{{ r.providerName || r.via || '—' }}</span>
        <span class="timeline-tokens">
          输入 {{ r.inputTokens ?? '—' }} / 输出 {{ r.outputTokens ?? '—' }}
          <template v-if="r.cacheReadTokens">· 缓存 {{ r.cacheReadTokens }}</template>
        </span>
        <span class="timeline-time">{{ formatTime(r.createdAt) }}</span>
      </div>
      <p v-if="r.forwardError" class="note err">{{ r.forwardError }}</p>

      <div v-if="expandedId === r.id" class="timeline-detail">
        <div v-if="loading" class="muted">加载中…</div>
        <p v-else-if="error" class="note err">{{ error }}</p>
        <template v-else-if="detail">
          <div class="timeline-detail-meta">请求 ID：{{ detail.id }}</div>
          <h4>请求参数</h4>
          <pre class="req-json">{{ formatJson(detail.requestJson) }}</pre>
          <template v-if="detail.replyContent">
            <h4>回复内容</h4>
            <pre class="req-json">{{ detail.replyContent }}</pre>
          </template>
          <p v-if="detail.forwardError" class="note err">失败原因：{{ detail.forwardError }}</p>
        </template>
      </div>
    </div>
  </section>
</template>
