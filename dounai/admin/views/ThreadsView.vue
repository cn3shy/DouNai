<script setup lang="ts">
import { ref, watch } from 'vue';
import ThreadDetail from '../components/threads/ThreadDetail.vue';
import ThreadIndex from '../components/threads/ThreadIndex.vue';
import { navigate } from '../router';
import {
  blacklistThread,
  deleteThread,
  deleteThreads,
  setStatusText,
  state,
} from '../store';

const banner = ref('');

function report(message: string): void {
  banner.value = message;
}

function updateStatus(): void {
  const count = state.threads.length;
  setStatusText(`最近 ${count} 条会话${count >= 200 ? '（上限）' : ''}`);
}

watch(() => state.threads.length, updateStatus, { immediate: true });

function onSelect(id: string): void {
  navigate('threads', id);
}

async function onDelete(id: string): Promise<void> {
  const wasSelected = state.selectedId === id;
  try {
    await deleteThread(id);
    if (wasSelected) navigate('threads');
    report('已删除这条会话');
  } catch (error) {
    report(error instanceof Error ? error.message : '删除失败');
  }
}

async function onBatchDelete(ids: string[]): Promise<void> {
  const wasSelected = state.selectedId !== null && ids.includes(state.selectedId);
  try {
    const result = await deleteThreads(ids);
    if (wasSelected) navigate('threads');
    const failed = result.failedJobs > 0 ? `，${result.failedJobs} 条请求清理失败` : '';
    report(`已删除 ${result.deleted} 条会话${failed}`);
  } catch (error) {
    report(error instanceof Error ? error.message : '批量删除失败');
  }
}

async function onBlacklist(id: string, next: boolean): Promise<void> {
  try {
    await blacklistThread(id, next);
    report(next ? '已拉黑这条会话' : '已解除拉黑');
  } catch (error) {
    report(error instanceof Error ? error.message : '操作失败');
  }
}

function onDetailDelete(): void {
  const id = state.detail?.thread.id;
  if (id) void onDelete(id);
}

function onDetailBlacklist(next: boolean): void {
  const id = state.detail?.thread.id;
  if (id) void onBlacklist(id, next);
}
</script>

<template>
  <div class="dn-threads" :class="{ 'has-detail': state.detail !== null }">
    <ThreadIndex
      :threads="state.threads"
      :selected-id="state.selectedId"
      @select="onSelect"
      @delete="onDelete"
      @blacklist="onBlacklist"
      @batch-delete="onBatchDelete"
    />

    <section class="dn-thread-pane">
      <p v-if="banner !== ''" class="dn-banner" role="status">{{ banner }}</p>

      <ThreadDetail
        v-if="state.detail"
        :detail="state.detail"
        @delete="onDetailDelete"
        @toggle-blacklist="onDetailBlacklist"
        @back="navigate('threads')"
      />

      <div v-else class="dn-empty">
        <strong>选择一条会话</strong>
        <span>豆奶页与 /v1 网关的对话都会归并到这里，可查看、拉黑或删除。</span>
      </div>
    </section>
  </div>
</template>
