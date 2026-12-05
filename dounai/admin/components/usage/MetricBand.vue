<script setup lang="ts">
import { computed } from 'vue';
import { formatCost, formatTokens } from '../../../src/utils/format';
import type { UsageResponse } from '../../types';

const props = defineProps<{ totals: UsageResponse['totals'] }>();

const costCurrencies = computed(() =>
  Object.keys(props.totals.costs).filter((key) => key !== 'unpricedRequests'));
</script>

<template>
  <section class="dn-metric-band" aria-label="用量汇总">
    <div class="dn-metric">
      <span class="dn-metric-label">请求数</span>
      <span class="dn-metric-value dn-num">{{ totals.requests }}</span>
    </div>
    <div class="dn-metric">
      <span class="dn-metric-label">输入 token</span>
      <span class="dn-metric-value dn-num">{{ formatTokens(totals.inputTokens) }}</span>
    </div>
    <div class="dn-metric">
      <span class="dn-metric-label">输出 token</span>
      <span class="dn-metric-value dn-num">{{ formatTokens(totals.outputTokens) }}</span>
    </div>
    <div class="dn-metric">
      <span class="dn-metric-label">缓存命中率</span>
      <span class="dn-metric-value dn-num">{{ (totals.cacheHitRate * 100).toFixed(1) }}%</span>
    </div>
    <div v-for="currency in costCurrencies" :key="currency" class="dn-metric">
      <span class="dn-metric-label">估算花费（{{ currency }}）</span>
      <span class="dn-metric-value dn-num">{{ formatCost(totals.costs[currency], currency) }}</span>
    </div>
  </section>
</template>
