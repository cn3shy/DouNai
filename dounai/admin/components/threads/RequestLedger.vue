<script setup lang="ts">
import { ref } from 'vue';
import StatusDot from '../../../src/components/shared/StatusDot.vue';
import { formatDateTime, formatJson, statusLabel } from '../../../src/utils/format';
import { fetchRequestDetail } from '../../store';
import type { RequestDetail, ThreadRequest } from '../../types';

defineProps<{ requests: ThreadRequest[] }>();

const open = ref(false);
const expandedId = ref<string | null>(null);
const detail = ref<RequestDetail | null>(null);
const loading = ref(false);
const error = ref('');
let seq = 0;

function toneOf(status: string): 'pending' | 'done' | 'failed' {
  if (status === 'pending') return 'pending';
  if (status === 'completed' || status === 'replied') return 'done';
  return 'failed';
}

async function toggle(id: string): Promise<void> {
  if (expandedId.value === id) {
    seq += 1;
    expandedId.value = null;
    detail.value = null;
    error.value = '';
    loading.value = false;
    return;
  }
  const current = ++seq;
  expandedId.value = id;
  detail.value = null;
  error.value = '';
  loading.value = true;
  try {
    const result = await fetchRequestDetail(id);
    if (seq === current && expandedId.value === id) detail.value = result;
  } catch {
    if (seq === current && expandedId.value === id) error.value = '详情加载失败';
  } finally {
    if (seq === current) loading.value = false;
  }
}
</script>

<template>
  <section class="dn-ledger">
    <button class="dn-ledger-head" type="button" :aria-expanded="open" @click="open = !open">
      <span class="dn-ledger-title">请求账本</span>
      <span class="dn-tag">最近 100 条</span>
      <span class="dn-muted">{{ requests.length }} 条</span>
      <span class="dn-ledger-chev" :class="{ open }">▾</span>
    </button>

    <div v-if="open" class="dn-ledger-body">
      <div v-if="requests.length === 0" class="dn-empty">这个会话还没有请求记录</div>

      <div v-for="request in requests" :key="request.id" class="dn-ledger-item">
        <button class="dn-ledger-row" type="button" :aria-expanded="expandedId === request.id" @click="toggle(request.id)">
          <StatusDot :tone="toneOf(request.status)" :label="statusLabel(request.status)" />
          <span class="dn-ledger-model">{{ request.model || '—' }}</span>
          <span class="dn-ledger-via">{{ request.providerName || request.via || '—' }}</span>
          <span class="dn-ledger-tokens">
            输入 {{ request.inputTokens ?? '—' }} / 输出 {{ request.outputTokens ?? '—' }}
            <template v-if="request.cacheReadTokens"> · 缓存 {{ request.cacheReadTokens }}</template>
          </span>
          <span class="dn-ledger-time">{{ formatDateTime(request.createdAt) }}</span>
        </button>

        <p v-if="request.forwardError" class="dn-ledger-error">转发失败：{{ request.forwardError }}</p>

        <div v-if="expandedId === request.id" class="dn-ledger-detail">
          <div v-if="loading" class="dn-muted">加载中…</div>
          <p v-else-if="error !== ''" class="dn-ledger-error">{{ error }}</p>
          <template v-else-if="detail">
            <div class="dn-ledger-meta">
              <span>请求 ID：{{ detail.id }}</span>
              <span v-if="detail.billingModel">计费模型：{{ detail.billingModel }}</span>
              <span v-if="detail.tokenSource">
                Token 来源：{{ detail.tokenSource === 'upstream' ? '上游回报' : '估算' }}
              </span>
            </div>
            <h3>请求参数</h3>
            <pre class="dn-code dn-ledger-json">{{ formatJson(detail.requestJson) }}</pre>
            <template v-if="detail.replyContent">
              <h3>回复内容</h3>
              <pre class="dn-code dn-ledger-json">{{ detail.replyContent }}</pre>
            </template>
            <p v-if="detail.forwardError" class="dn-ledger-error">失败原因：{{ detail.forwardError }}</p>
          </template>
        </div>
      </div>
    </div>
  </section>
</template>
