<script setup lang="ts">
import StatusDot from '../../../src/components/shared/StatusDot.vue';
import AppIcon from '../../../src/components/shared/AppIcon.vue';
import { formatDateTime, formatJson, formatTokens, statusLabel } from '../../../src/utils/format';
import type { RequestDetail, RequestRecord } from '../../types';

defineProps<{
  requests: RequestRecord[];
  expandedId: string | null;
  detail: RequestDetail | null;
  loadingDetail: boolean;
  errorDetail: string;
}>();

defineEmits<{
  expand: [id: string];
  'open-thread': [id: string];
}>();

function toneOf(status: string): 'pending' | 'done' | 'failed' {
  if (status === 'pending') return 'pending';
  if (status === 'completed' || status === 'replied') return 'done';
  return 'failed';
}

function modeLabel(mode: string): string {
  if (mode === 'stream') return '流式';
  if (mode === 'non_stream') return '非流式';
  return mode || '—';
}
</script>

<template>
  <div class="dn-req-table">
    <div class="dn-req-head">
      <span>状态</span>
      <span>时间</span>
      <span>协议 · 模式</span>
      <span>来源</span>
      <span>模型（会话）</span>
      <span>厂商</span>
      <span>预览</span>
      <span></span>
    </div>

    <div v-for="request in requests" :key="request.id" class="dn-req-item">
      <button
        class="dn-req-row"
        type="button"
        :aria-expanded="expandedId === request.id"
        @click="$emit('expand', request.id)"
      >
        <span class="dn-req-status" data-label="状态">
          <StatusDot :tone="toneOf(request.status)" :label="statusLabel(request.status)" />
        </span>
        <span class="dn-req-time" data-label="时间">{{ formatDateTime(request.createdAt) }}</span>
        <span class="dn-req-protocol" data-label="协议">{{ request.protocol }} · {{ modeLabel(request.mode) }}</span>
        <span class="dn-req-source" data-label="来源" :title="request.sourceUa">
          {{ request.sourceClient || '未知来源' }} · {{ request.sourceIp }}
        </span>
        <span class="dn-req-model" data-label="模型">{{ request.model || '—' }}</span>
        <span class="dn-req-provider" data-label="厂商">{{ request.providerName || request.via || '—' }}</span>
        <span class="dn-req-preview" data-label="预览" :title="request.requestPreview">{{ request.requestPreview }}</span>
        <span class="dn-req-caret" aria-hidden="true">
          <AppIcon name="chevron-down" :size="14" />
        </span>
      </button>

      <div v-if="expandedId === request.id" class="dn-req-detail">
        <div v-if="loadingDetail" class="dn-muted">加载中…</div>
        <p v-else-if="errorDetail !== ''" class="dn-req-error">{{ errorDetail }}</p>

        <template v-else-if="detail">
          <div class="dn-req-meta">
            <button class="dn-btn dn-btn--sm" type="button" @click.stop="$emit('open-thread', detail.threadId)">
              查看会话
            </button>
            <span>请求 ID：{{ detail.id }}</span>
            <span v-if="detail.threadTitle">会话：{{ detail.threadTitle }}</span>
            <span v-if="detail.billingModel">计费模型：{{ detail.billingModel }}</span>
            <span v-if="detail.tokenSource">
              Token 来源：{{ detail.tokenSource === 'upstream' ? '上游回报' : '估算' }}
            </span>
            <span class="dn-num">
              输入 {{ formatTokens(detail.inputTokens) }} · 输出 {{ formatTokens(detail.outputTokens) }}
              <template v-if="detail.cacheReadTokens"> · 缓存 {{ formatTokens(detail.cacheReadTokens) }}</template>
            </span>
          </div>

          <h3>请求参数</h3>
          <pre class="dn-code dn-req-json">{{ formatJson(detail.requestJson) }}</pre>

          <template v-if="detail.replyContent">
            <h3>回复内容</h3>
            <pre class="dn-code dn-req-json">{{ detail.replyContent }}</pre>
          </template>

          <p v-if="detail.forwardError" class="dn-req-error">转发失败：{{ detail.forwardError }}</p>
        </template>
      </div>
    </div>

    <div v-if="requests.length === 0" class="dn-empty">
      <strong>没有匹配的请求</strong>
      <span>换一个状态、协议或时间范围试试</span>
    </div>
  </div>
</template>
