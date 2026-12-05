<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import RequestTable from '../components/requests/RequestTable.vue';
import { navigate } from '../router';
import { fetchRequestDetail, fetchRequests, setStatusText } from '../store';
import { formatClock } from '../../src/utils/format';
import { fallbackOffset, pageInfo, requestParams, type RequestFilterState } from '../utils/requests';
import type { RequestDetail, RequestRecord } from '../types';

const LIMIT = 50;

const filters = reactive<RequestFilterState>({ status: '', protocol: '', q: '', from: '', to: '' });
const items = ref<RequestRecord[]>([]);
const total = ref(0);
const offset = ref(0);
const loading = ref(false);
const error = ref('');
const live = ref(true);
const lastUpdated = ref(0);
const timeDetails = ref<HTMLDetailsElement | null>(null);

const expandedId = ref<string | null>(null);
const detail = ref<RequestDetail | null>(null);
const detailLoading = ref(false);
const detailError = ref('');

let loadSeq = 0;
let detailSeq = 0;
let timer: number | null = null;

const page = computed(() => pageInfo(total.value, offset.value, LIMIT));
const statusChips = [
  { value: '', label: '全部' },
  { value: 'pending', label: '进行中' },
  { value: 'completed', label: '已完成' },
  { value: 'failed', label: '失败' },
];

function closeDetail(): void {
  detailSeq += 1;
  expandedId.value = null;
  detail.value = null;
  detailError.value = '';
  detailLoading.value = false;
}

async function load(): Promise<void> {
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    const result = await fetchRequests(requestParams(filters, offset.value, LIMIT));
    if (seq !== loadSeq) return;
    if (result.requests.length === 0 && offset.value > 0 && result.total > 0) {
      const next = fallbackOffset(result.total, offset.value, LIMIT);
      if (next !== offset.value) {
        offset.value = next;
        await load();
        return;
      }
    }
    items.value = result.requests;
    total.value = result.total;
    lastUpdated.value = Date.now();
    setStatusText(`最后更新 ${formatClock(lastUpdated.value)} · 共 ${result.total} 条`);
  } catch {
    if (seq === loadSeq) error.value = '加载失败，请稍后重试';
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
}

function applyFilters(): void {
  offset.value = 0;
  closeDetail();
  timeDetails.value?.removeAttribute('open');
  void load();
}

function resetFilters(): void {
  filters.status = '';
  filters.protocol = '';
  filters.q = '';
  filters.from = '';
  filters.to = '';
  applyFilters();
}

function prevPage(): void {
  if (offset.value === 0) return;
  offset.value = Math.max(0, offset.value - LIMIT);
  closeDetail();
  void load();
}

function nextPage(): void {
  if (offset.value + LIMIT >= total.value) return;
  offset.value += LIMIT;
  closeDetail();
  void load();
}

async function toggleDetail(id: string): Promise<void> {
  if (expandedId.value === id) {
    closeDetail();
    return;
  }
  const seq = ++detailSeq;
  expandedId.value = id;
  detail.value = null;
  detailError.value = '';
  detailLoading.value = true;
  try {
    const result = await fetchRequestDetail(id);
    if (seq === detailSeq && expandedId.value === id) detail.value = result;
  } catch {
    if (seq === detailSeq && expandedId.value === id) detailError.value = '详情加载失败';
  } finally {
    if (seq === detailSeq) detailLoading.value = false;
  }
}

onMounted(() => {
  void load();
  timer = window.setInterval(() => {
    if (live.value && !loading.value && expandedId.value === null) void load();
  }, 5000);
});

onBeforeUnmount(() => {
  if (timer !== null) window.clearInterval(timer);
  loadSeq += 1;
  detailSeq += 1;
});
</script>

<template>
  <div class="dn-requests">
    <div class="dn-req-filters">
      <div class="dn-segmented">
        <button
          v-for="chip in statusChips"
          :key="chip.value"
          type="button"
          :class="{ active: filters.status === chip.value }"
          @click="filters.status = chip.value; applyFilters()"
        >
          {{ chip.label }}
        </button>
      </div>

      <select v-model="filters.protocol" class="dn-req-select" aria-label="协议" @change="applyFilters">
        <option value="">全部协议</option>
        <option value="openai">OpenAI</option>
        <option value="anthropic">Anthropic</option>
        <option value="console">Console</option>
      </select>

      <input
        v-model="filters.q"
        class="dn-req-search"
        type="search"
        placeholder="搜索请求内容 / 会话标题"
        aria-label="搜索请求"
        @keydown.enter="applyFilters"
      />

      <details ref="timeDetails" class="dn-req-time">
        <summary class="dn-btn dn-btn--sm">时间范围</summary>
        <div class="dn-req-time-panel">
          <label>开始 <input v-model="filters.from" type="datetime-local" /></label>
          <label>结束 <input v-model="filters.to" type="datetime-local" /></label>
          <div class="dn-req-time-actions">
            <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="filters.from = ''; filters.to = ''; applyFilters()">
              清除
            </button>
            <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" @click="applyFilters">应用</button>
          </div>
        </div>
      </details>

      <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" @click="applyFilters">查询</button>
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="resetFilters">重置</button>

      <label class="dn-check dn-req-live">
        <input v-model="live" type="checkbox" />
        实时刷新
      </label>
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" :disabled="loading" @click="load">
        {{ loading ? '刷新中…' : '刷新' }}
      </button>
    </div>

    <p v-if="error !== ''" class="dn-banner" role="alert">
      {{ error }}
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="load">重试</button>
    </p>

    <div v-if="loading && items.length === 0" class="dn-empty">加载中…</div>
    <RequestTable
      v-else
      :requests="items"
      :expanded-id="expandedId"
      :detail="detail"
      :loading-detail="detailLoading"
      :error-detail="detailError"
      @expand="toggleDetail"
      @open-thread="navigate('threads', $event)"
    />

    <footer class="dn-req-pager">
      <span class="dn-muted">共 {{ total }} 条 · 第 {{ page.page }} / {{ page.pages }} 页</span>
      <div>
        <button class="dn-btn dn-btn--sm" type="button" :disabled="!page.canPrev" @click="prevPage">上一页</button>
        <button class="dn-btn dn-btn--sm" type="button" :disabled="!page.canNext" @click="nextPage">下一页</button>
      </div>
    </footer>
  </div>
</template>
