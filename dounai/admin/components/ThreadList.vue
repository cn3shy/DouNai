<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { blacklistThread, deleteThread, deleteThreads } from '../store';
import type { ThreadSummary } from '../types';

const props = defineProps<{ threads: ThreadSummary[]; selectedId: string | null }>();
const emit = defineEmits<{ select: [id: string] }>();

const batchMode = ref(false);
const selected = ref<Set<string>>(new Set());
const q = ref('');
const filter = ref<'all' | 'page' | 'gateway' | 'blacklisted'>('all');

const filters: Array<{ key: typeof filter.value; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'page', label: '豆奶' },
  { key: 'gateway', label: '网关' },
  { key: 'blacklisted', label: '已拉黑' },
];

const filtered = computed(() => props.threads.filter((t) => {
  const hitFilter = filter.value === 'all'
    || (filter.value === 'blacklisted' ? t.blacklisted : t.origin === filter.value);
  const keyword = q.value.trim().toLowerCase();
  const hitSearch = keyword === ''
    || [t.title, t.sourceClient, t.sourceIp, t.lastMessage]
      .some((v) => (v ?? '').toLowerCase().includes(keyword));
  return hitFilter && hitSearch;
}));

const allSelected = computed(() =>
  filtered.value.length > 0 && filtered.value.every((t) => selected.value.has(t.id)));
const selectedThreads = computed(() => filtered.value.filter((t) => selected.value.has(t.id)));

// 列表刷新后清掉已经不存在的选中项
watch(() => props.threads, (threads) => {
  const alive = new Set(threads.map((t) => t.id));
  const next = new Set([...selected.value].filter((id) => alive.has(id)));
  if (next.size !== selected.value.size) selected.value = next;
});

function timeAgo(ts: number): string {
  const s = Math.max(0, Math.floor((Date.now() - ts) / 1000));
  if (s < 60) return '刚刚';
  if (s < 3600) return `${Math.floor(s / 60)} 分钟前`;
  if (s < 86400) return `${Math.floor(s / 3600)} 小时前`;
  return new Date(ts).toLocaleDateString();
}

function toggleBatch(): void {
  batchMode.value = !batchMode.value;
  if (!batchMode.value) selected.value = new Set();
}

function toggle(id: string): void {
  const next = new Set(selected.value);
  if (next.has(id)) next.delete(id); else next.add(id);
  selected.value = next;
}

function toggleAll(): void {
  selected.value = allSelected.value
    ? new Set()
    : new Set(filtered.value.map((t) => t.id));
}

function onRowClick(id: string): void {
  if (batchMode.value) toggle(id);
  else emit('select', id);
}

async function onBatchDelete(): Promise<void> {
  const items = selectedThreads.value;
  if (items.length === 0) return;
  if (!confirm(`删除选中的 ${items.length} 条会话？\n消息与请求记录一并删除，不可恢复。`)) return;
  try {
    const res = await deleteThreads(items.map((t) => t.id));
    selected.value = new Set();
    batchMode.value = false;
    if (res.deleted < items.length) {
      alert(`已删除 ${res.deleted} 条，${items.length - res.deleted} 条未找到`);
    }
  } catch {
    alert('批量删除失败，请刷新页面后重试');
  }
}

async function onDelete(t: ThreadSummary): Promise<void> {
  if (!confirm(`删除会话「${t.title || '无标题'}」？\n消息与请求记录一并删除，不可恢复。`)) return;
  try {
    await deleteThread(t.id);
  } catch {
    alert('删除失败，请刷新页面后重试');
  }
}

async function onBlacklist(t: ThreadSummary): Promise<void> {
  if (t.blacklisted) {
    try {
      await blacklistThread(t.id, false);
    } catch {
      alert('解除拉黑失败，请刷新页面后重试');
    }
    return;
  }
  if (!confirm(`拉黑会话「${t.title || '无标题'}」？\n拉黑后该会话的新请求会被直接拒绝（403），随时可解除。`)) return;
  try {
    await blacklistThread(t.id, true);
  } catch {
    alert('拉黑失败，请刷新页面后重试');
  }
}
</script>

<template>
  <div class="thread-filters">
    <input v-model="q" class="thread-search" placeholder="搜索会话 / 来源 / 内容" />
    <div class="thread-filter-chips">
      <button
        v-for="f in filters"
        :key="f.key"
        class="ghost-btn small"
        :class="{ active: filter === f.key }"
        @click="filter = f.key"
      >{{ f.label }}</button>
    </div>
  </div>

  <div class="thread-toolbar">
    <button v-if="!batchMode" class="ghost-btn small" @click="toggleBatch">批量管理</button>
    <template v-else>
      <label class="batch-all">
        <input type="checkbox" :checked="allSelected" @change="toggleAll" />
        全选
      </label>
      <button class="ghost-btn small danger" :disabled="selected.size === 0" @click="onBatchDelete">
        删除选中 ({{ selected.size }})
      </button>
      <button class="ghost-btn small" @click="toggleBatch">退出</button>
    </template>
  </div>

  <div class="thread-list">
    <div v-if="filtered.length === 0" class="empty-hint">
      {{ threads.length === 0 ? '暂无会话' : '没有匹配的会话' }}
    </div>
    <div
      v-for="t in filtered"
      :key="t.id"
      class="thread-item"
      :class="{ selected: t.id === selectedId, blacklisted: t.blacklisted, checked: selected.has(t.id) }"
      role="button"
      tabindex="0"
      @click="onRowClick(t.id)"
      @keydown.enter.prevent="onRowClick(t.id)"
      @keydown.space.prevent="onRowClick(t.id)"
    >
      <div class="row1">
        <input
          v-if="batchMode"
          class="thread-check"
          type="checkbox"
          :checked="selected.has(t.id)"
          @click.stop="toggle(t.id)"
        />
        <span class="title">{{ t.title || '（无标题）' }}</span>
        <span v-if="t.blacklisted" class="tag blacklisted-tag" title="已拉黑：该会话的新请求会被直接拒绝">已拉黑</span>
        <template v-if="!batchMode">
          <button
            class="thread-del thread-ban"
            :title="t.blacklisted ? '解除拉黑' : '拉黑这条会话'"
            @click.stop="onBlacklist(t)"
          >{{ t.blacklisted ? '✓' : '🚫' }}</button>
          <button class="thread-del" title="删除这条会话" @click.stop="onDelete(t)">✕</button>
        </template>
      </div>
      <div class="row2">
        <span class="tag origin" :class="t.origin">{{ t.origin === 'page' ? '豆奶' : '网关' }}</span>
        <span class="tag source" :title="t.sourceUa">{{ t.sourceClient || '未知来源' }}</span>
        <span class="tag ip">{{ t.sourceIp }}</span>
        <span class="time">{{ timeAgo(t.updatedAt) }}</span>
      </div>
      <div class="preview">{{ t.lastMessage }}</div>
    </div>
  </div>
</template>
