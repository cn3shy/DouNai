<script setup lang="ts">
import {
  BarElement,
  CategoryScale,
  Chart as ChartJS,
  Legend,
  LinearScale,
  LineElement,
  PointElement,
  Tooltip,
  type ChartOptions,
} from 'chart.js';
import { computed, onMounted, ref } from 'vue';
import { Bar, Line } from 'vue-chartjs';
import MetricBand from '../components/usage/MetricBand.vue';
import { api } from '../api';
import { setStatusText } from '../store';
import { formatClock, formatCost, formatTokens, localDateTimeToMs } from '../../src/utils/format';
import { chartOptions, chartPalette, dailyLabels } from '../utils/chart';
import { useTheme } from '../../src/utils/theme';
import type { UsageResponse } from '../types';

ChartJS.register(CategoryScale, LinearScale, PointElement, LineElement, BarElement, Tooltip, Legend);

type RangeKey = '7d' | '30d' | 'custom';

const { effective } = useTheme();
const dark = computed(() => effective.value === 'dark');

const range = ref<RangeKey>('7d');
const customOpen = ref(false);
const customFrom = ref('');
const customTo = ref('');
const loading = ref(false);
const error = ref('');
const data = ref<UsageResponse | null>(null);

const fromMs = computed<number | undefined>(() => {
  if (range.value === '7d') return Date.now() - 7 * 86_400_000;
  if (range.value === '30d') return Date.now() - 30 * 86_400_000;
  return localDateTimeToMs(customFrom.value);
});

const toMs = computed<number | undefined>(() => {
  if (range.value !== 'custom') return undefined;
  return localDateTimeToMs(customTo.value);
});

const canQuery = computed(() => range.value !== 'custom' || (customFrom.value !== '' && customTo.value !== ''));

function rangeLabel(): string {
  if (range.value === '30d') return '近 30 天';
  if (range.value === 'custom') return '自定义';
  return '近 7 天';
}

async function load(): Promise<void> {
  if (!canQuery.value) return;
  loading.value = true;
  error.value = '';
  try {
    data.value = await api.usage({ from: fromMs.value, to: toMs.value });
    setStatusText(`${rangeLabel()} · 最后更新 ${formatClock(Date.now())}`);
  } catch {
    error.value = '加载失败，请稍后重试';
  } finally {
    loading.value = false;
  }
}

function switchRange(key: '7d' | '30d'): void {
  range.value = key;
  customOpen.value = false;
  void load();
}

function applyCustom(): void {
  if (!canQuery.value) return;
  range.value = 'custom';
  customOpen.value = false;
  void load();
}

const palette = computed(() => chartPalette(dark.value));
const labels = computed(() => dailyLabels(data.value?.daily ?? []));

const dailyChart = computed(() => {
  const daily = data.value?.daily ?? [];
  const colors = palette.value;
  return {
    labels: labels.value,
    datasets: [
      {
        label: '输入 token',
        data: daily.map((item) => item.input_tokens),
        backgroundColor: colors.input,
        stack: 'tokens',
      },
      {
        label: '输出 token',
        data: daily.map((item) => item.output_tokens),
        backgroundColor: colors.output,
        stack: 'tokens',
      },
      {
        label: '缓存命中',
        data: daily.map((item) => item.cache_read_tokens),
        backgroundColor: colors.cache,
        stack: 'tokens',
      },
    ],
  };
});

const requestChart = computed(() => {
  const daily = data.value?.daily ?? [];
  return {
    labels: labels.value,
    datasets: [
      {
        label: '请求数',
        data: daily.map((item) => item.requests),
        borderColor: palette.value.line,
        backgroundColor: 'rgba(77, 107, 254, 0.16)',
        fill: true,
        tension: 0.3,
        pointRadius: 3,
      },
    ],
  };
});

const barOptions = computed<ChartOptions<'bar'>>(
  () => chartOptions(dark.value) as ChartOptions<'bar'>);
const lineOptions = computed<ChartOptions<'line'>>(
  () => chartOptions(dark.value, false) as ChartOptions<'line'>);

const byModel = computed(() => data.value?.byModel ?? []);
const byProvider = computed(() => data.value?.byProvider ?? []);
const bySource = computed(() => data.value?.bySource ?? []);

function modelCost(group: (typeof byModel.value)[number]): string {
  if (group.inputCost === undefined) return '未配价';
  return formatCost(
    (Number(group.inputCost) || 0) + (Number(group.cacheReadCost) || 0) + (Number(group.outputCost) || 0),
    group.currency ?? 'CNY',
  );
}

onMounted(() => void load());
</script>

<template>
  <div class="dn-usage">
    <div class="dn-usage-toolbar">
      <div class="dn-segmented">
        <button type="button" :class="{ active: range === '7d' }" @click="switchRange('7d')">近 7 天</button>
        <button type="button" :class="{ active: range === '30d' }" @click="switchRange('30d')">近 30 天</button>
        <button type="button" :class="{ active: range === 'custom' }" @click="customOpen = !customOpen">自定义</button>
      </div>
      <span class="dn-muted dn-usage-hint">日桶按 UTC 划分</span>

      <div v-if="customOpen" class="dn-usage-custom">
        <label>开始 <input v-model="customFrom" type="datetime-local" /></label>
        <label>结束 <input v-model="customTo" type="datetime-local" /></label>
        <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" :disabled="!canQuery || loading" @click="applyCustom">
          {{ loading ? '查询中…' : '查询' }}
        </button>
      </div>
    </div>

    <p v-if="error !== ''" class="dn-banner" role="alert">
      {{ error }}
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="load">重试</button>
    </p>

    <div v-if="data" class="dn-usage-body" :aria-busy="loading">
      <MetricBand :totals="data.totals" />

      <div class="dn-chart-grid">
        <section class="dn-chart-card">
          <header class="dn-chart-head">
            <h2>每日 Token 消耗（UTC）</h2>
            <div class="dn-chart-legend">
              <span><i class="dn-legend-dot dn-legend--input"></i>输入</span>
              <span><i class="dn-legend-dot dn-legend--output"></i>输出</span>
              <span><i class="dn-legend-dot dn-legend--cache"></i>缓存</span>
            </div>
          </header>
          <div class="dn-chart-box">
            <Bar :data="dailyChart" :options="barOptions" />
          </div>
        </section>

        <section class="dn-chart-card">
          <header class="dn-chart-head">
            <h2>每日请求趋势（UTC）</h2>
          </header>
          <div class="dn-chart-box">
            <Line :data="requestChart" :options="lineOptions" />
          </div>
        </section>
      </div>

      <div class="dn-usage-tables">
        <section class="dn-chart-card">
          <h2>按模型</h2>
          <table class="dn-usage-table">
            <thead>
              <tr><th>模型</th><th>请求</th><th>输入</th><th>输出</th><th>花费</th></tr>
            </thead>
            <tbody>
              <tr v-for="group in byModel" :key="group.name">
                <td class="dn-usage-name" :title="group.name">{{ group.name }}</td>
                <td class="dn-num">{{ group.requests }}</td>
                <td class="dn-num">{{ formatTokens(group.inputTokens) }}</td>
                <td class="dn-num">{{ formatTokens(group.outputTokens) }}</td>
                <td class="dn-num">{{ modelCost(group) }}</td>
              </tr>
              <tr v-if="byModel.length === 0"><td colspan="5" class="dn-muted">暂无数据</td></tr>
            </tbody>
          </table>
        </section>

        <section class="dn-chart-card">
          <h2>按厂商</h2>
          <table class="dn-usage-table">
            <thead>
              <tr><th>厂商</th><th>请求</th><th>输入</th><th>输出</th></tr>
            </thead>
            <tbody>
              <tr v-for="group in byProvider" :key="group.name">
                <td class="dn-usage-name" :title="group.name">{{ group.name }}</td>
                <td class="dn-num">{{ group.requests }}</td>
                <td class="dn-num">{{ formatTokens(group.inputTokens) }}</td>
                <td class="dn-num">{{ formatTokens(group.outputTokens) }}</td>
              </tr>
              <tr v-if="byProvider.length === 0"><td colspan="4" class="dn-muted">暂无数据</td></tr>
            </tbody>
          </table>
        </section>

        <section class="dn-chart-card">
          <h2>按来源</h2>
          <table class="dn-usage-table">
            <thead>
              <tr><th>来源</th><th>请求</th><th>输入</th><th>输出</th></tr>
            </thead>
            <tbody>
              <tr v-for="group in bySource" :key="group.name">
                <td class="dn-usage-name" :title="group.name">{{ group.name }}</td>
                <td class="dn-num">{{ group.requests }}</td>
                <td class="dn-num">{{ formatTokens(group.inputTokens) }}</td>
                <td class="dn-num">{{ formatTokens(group.outputTokens) }}</td>
              </tr>
              <tr v-if="bySource.length === 0"><td colspan="4" class="dn-muted">暂无数据</td></tr>
            </tbody>
          </table>
        </section>
      </div>

      <p class="dn-usage-footnote">
        日桶按后端 UTC 划分；范围边界仍按精确时间戳查询。统计只含版本升级后有 token 数据的请求，花费按模型单价估算。
        <template v-if="data.totals.costs.unpricedRequests > 0">
          另有 {{ data.totals.costs.unpricedRequests }} 条请求的模型未配价、未计入花费。
        </template>
      </p>
    </div>

    <div v-else-if="loading" class="dn-empty">加载中…</div>
  </div>
</template>
