<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import AppIcon from '../../../src/components/shared/AppIcon.vue';
import ConfirmDialog from '../../../src/components/shared/ConfirmDialog.vue';
import { timeAgo } from '../../../src/utils/format';
import { filterThreads, type ThreadFilter } from '../../utils/threads';
import type { ThreadSummary } from '../../types';

const props = defineProps<{ threads: ThreadSummary[]; selectedId: string | null }>();

const emit = defineEmits<{
  select: [id: string];
  delete: [id: string];
  blacklist: [id: string, next: boolean];
  'batch-delete': [ids: string[]];
}>();

const query = ref('');
const filter = ref<ThreadFilter>('all');
const batchMode = ref(false);
const selected = ref<Set<string>>(new Set());
const menuId = ref<string | null>(null);

const filters: Array<{ key: ThreadFilter; label: string }> = [
  { key: 'all', label: '全部' },
  { key: 'page', label: '豆奶' },
  { key: 'gateway', label: '网关' },
  { key: 'blacklisted', label: '已拉黑' },
];

interface ConfirmState {
  title: string;
  body: string;
  label: string;
  danger: boolean;
  action: () => void;
}

const confirmState = ref<ConfirmState | null>(null);

const filtered = computed(() => filterThreads(props.threads, filter.value, query.value));
const selectedVisible = computed(() =>
  filtered.value.filter((thread) => selected.value.has(thread.id)));
const allSelected = computed(() =>
  filtered.value.length > 0 && filtered.value.every((thread) => selected.value.has(thread.id)));

function ask(options: Omit<ConfirmState, 'danger'> & { danger?: boolean }): void {
  confirmState.value = { danger: false, ...options };
}

function runConfirm(): void {
  const state = confirmState.value;
  confirmState.value = null;
  state?.action();
}

function toggleBatch(): void {
  batchMode.value = !batchMode.value;
  if (!batchMode.value) selected.value = new Set();
  menuId.value = null;
}

function toggle(id: string): void {
  const next = new Set(selected.value);
  if (next.has(id)) next.delete(id);
  else next.add(id);
  selected.value = next;
}

function toggleAll(): void {
  selected.value = allSelected.value
    ? new Set()
    : new Set(filtered.value.map((thread) => thread.id));
}

function onRowClick(id: string): void {
  if (batchMode.value) toggle(id);
  else emit('select', id);
}

function askDelete(thread: ThreadSummary): void {
  menuId.value = null;
  ask({
    title: `删除会话「${thread.title || '无标题'}」？`,
    body: '消息与请求记录一并删除，不可恢复。',
    label: '删除',
    danger: true,
    action: () => emit('delete', thread.id),
  });
}

function askBlacklist(thread: ThreadSummary): void {
  menuId.value = null;
  const next = !thread.blacklisted;
  ask({
    title: next ? `拉黑会话「${thread.title || '无标题'}」？` : '解除拉黑这个会话？',
    body: next
      ? '拉黑后该会话的新请求会被直接拒绝（403），随时可以解除。'
      : '解除后该会话会重新接受请求。',
    label: next ? '拉黑' : '解除拉黑',
    danger: next,
    action: () => emit('blacklist', thread.id, next),
  });
}

function askBatchDelete(): void {
  const ids = selectedVisible.value.map((thread) => thread.id);
  if (ids.length === 0) return;
  ask({
    title: `删除选中的 ${ids.length} 条会话？`,
    body: '消息与请求记录一并删除，不可恢复。',
    label: '删除',
    danger: true,
    action: () => {
      emit('batch-delete', ids);
      selected.value = new Set();
      batchMode.value = false;
    },
  });
}

function onDocumentClick(event: MouseEvent): void {
  if (menuId.value === null) return;
  const target = event.target as HTMLElement | null;
  if (target?.closest('.dn-thread-menu-wrap') === null) menuId.value = null;
}

onMounted(() => document.addEventListener('click', onDocumentClick));
onBeforeUnmount(() => document.removeEventListener('click', onDocumentClick));
</script>

<template>
  <aside class="dn-thread-index" aria-label="会话索引">
    <div class="dn-thread-index-head">
      <input v-model="query" class="dn-thread-search" type="search" placeholder="搜索会话" aria-label="搜索会话" />
    </div>

    <div class="dn-thread-toolbar">
      <div class="dn-segmented">
        <button
          v-for="item in filters"
          :key="item.key"
          type="button"
          :class="{ active: filter === item.key }"
          @click="filter = item.key"
        >
          {{ item.label }}
        </button>
      </div>
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="toggleBatch">
        {{ batchMode ? '退出批量' : '批量' }}
      </button>
    </div>

    <div v-if="batchMode" class="dn-thread-batchbar">
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="toggleAll">
        {{ allSelected ? '取消全选' : '全选' }}
      </button>
      <span class="dn-muted">已选 {{ selectedVisible.length }} 条</span>
      <button class="dn-btn dn-btn--danger dn-btn--sm" type="button" :disabled="selectedVisible.length === 0" @click="askBatchDelete">
        删除选中
      </button>
    </div>

    <div class="dn-thread-list">
      <div v-if="threads.length === 0" class="dn-empty">
        <strong>还没有会话</strong>
        <span>豆奶页与 /v1 网关的新请求会出现在这里</span>
      </div>
      <div v-else-if="filtered.length === 0" class="dn-empty">没有匹配的会话</div>

      <div
        v-for="thread in filtered"
        :key="thread.id"
        class="dn-thread-row"
        :class="{ active: thread.id === selectedId, selected: selected.has(thread.id) }"
      >
        <button
          v-if="batchMode"
          class="dn-checkbox"
          :class="{ on: selected.has(thread.id) }"
          type="button"
          :aria-pressed="selected.has(thread.id)"
          aria-label="选择会话"
          @click.stop="toggle(thread.id)"
        >
          <AppIcon v-if="selected.has(thread.id)" name="check" :size="12" />
        </button>

        <button class="dn-thread-open" type="button" @click="onRowClick(thread.id)">
          <span class="dn-thread-title">
            <span class="dn-thread-title-text">{{ thread.title || '（无标题）' }}</span>
            <span v-if="thread.blacklisted" class="dn-dot dn-dot--failed" title="已拉黑"></span>
            <span v-if="thread.origin === 'page'" class="dn-tag">豆奶</span>
          </span>
          <span class="dn-thread-meta">
            {{ thread.sourceClient || '未知来源' }} · {{ thread.sourceIp }} · {{ timeAgo(thread.updatedAt) }}
          </span>
        </button>

        <div v-if="!batchMode" class="dn-thread-menu-wrap">
          <button class="dn-thread-more" type="button" title="更多操作" aria-label="更多操作" @click.stop="menuId = menuId === thread.id ? null : thread.id">
            <AppIcon name="more" :size="16" />
          </button>
          <div v-if="menuId === thread.id" class="dn-thread-menu">
            <button type="button" @click.stop="askBlacklist(thread)">
              {{ thread.blacklisted ? '解除拉黑' : '拉黑会话' }}
            </button>
            <button class="danger" type="button" @click.stop="askDelete(thread)">删除会话</button>
          </div>
        </div>
      </div>
    </div>

    <div v-if="threads.length >= 200" class="dn-thread-limit">仅显示最近 200 条会话</div>

    <ConfirmDialog
      :open="confirmState !== null"
      :title="confirmState?.title ?? ''"
      :body="confirmState?.body ?? ''"
      :confirm-label="confirmState?.label ?? '确认'"
      :danger="confirmState?.danger ?? false"
      @confirm="runConfirm"
      @cancel="confirmState = null"
    />
  </aside>
</template>
