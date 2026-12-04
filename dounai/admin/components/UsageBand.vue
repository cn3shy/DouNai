<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { api } from '../api';
import type { UsageResponse } from '../types';

defineProps<{ open: boolean }>();
defineEmits<{ 'update:open': [open: boolean]; 'open-search': [] }>();

const summary = ref<UsageResponse | null>(null);
const failed = ref(false);

const tokens = computed(() => {
  const totals = summary.value?.totals;
  return totals ? totals.inputTokens + totals.outputTokens : 0;
});

const cost = computed(() => {
  const costs = summary.value?.totals.costs;
  if (!costs) return '';
  for (const [currency, value] of Object.entries(costs)) {
    if (currency === 'unpricedRequests') continue;
    const n = Number(value);
    if (!Number.isFinite(n)) continue;
    const symbol = currency === 'USD' ? '$' : '¥';
    return symbol + (n >= 0.01 ? n.toFixed(4) : n.toPrecision(3));
  }
  return '';
});

function formatTokens(n: number): string {
  if (n >= 1_000_000) return (n / 1_000_000).toFixed(2) + 'M';
  if (n >= 1_000) return (n / 1_000).toFixed(1) + 'K';
  return String(n);
}

onMounted(async () => {
  try {
    summary.value = await api.usage({ from: Date.now() - 7 * 86_400_000 });
  } catch {
    failed.value = true;
  }
});
</script>

<template>
  <div class="usage-band">
    <div class="usage-chips">
      <span v-if="failed" class="muted">统计加载失败</span>
      <span v-else-if="summary === null" class="muted">统计加载中…</span>
      <template v-else>
        <span class="usage-chip">近 7 天请求 <b>{{ summary.totals.requests }}</b></span>
        <span class="usage-chip">Token <b>{{ formatTokens(tokens) }}</b></span>
        <span v-if="cost" class="usage-chip">花费 <b>{{ cost }}</b></span>
      </template>
    </div>
    <button class="ghost-btn small" @click="$emit('update:open', !open)">
      {{ open ? '收起统计' : '展开统计' }}
    </button>
    <button class="ghost-btn small" @click="$emit('open-search')">请求检索</button>
  </div>
</template>
