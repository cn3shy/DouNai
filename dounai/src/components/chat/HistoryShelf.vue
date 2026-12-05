<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue';
import AppIcon from '../shared/AppIcon.vue';
import { groupByDay, timeAgo } from '../../utils/format';
import type { Conversation } from '../../types';

const props = withDefaults(
  defineProps<{
    conversations: Conversation[];
    currentId: string | null;
    open: boolean;
    limitReached?: boolean;
    booting?: boolean;
  }>(),
  { limitReached: false, booting: false },
);

const emit = defineEmits<{
  select: [id: string];
  delete: [id: string];
  close: [];
  'new-chat': [];
}>();

const query = ref('');
const pendingDeleteId = ref<string | null>(null);
const searchInput = ref<HTMLInputElement | null>(null);
let previousFocus: HTMLElement | null = null;

watch(
  () => props.open,
  (open) => {
    if (open) {
      previousFocus = document.activeElement as HTMLElement | null;
      void nextTick(() => searchInput.value?.focus());
    } else if (previousFocus && document.contains(previousFocus)) {
      previousFocus.focus();
      previousFocus = null;
    }
  },
);

const filtered = computed(() => {
  const keyword = query.value.trim().toLowerCase();
  if (keyword === '') return props.conversations;
  return props.conversations.filter((conversation) =>
    [conversation.title, conversation.lastMessage ?? '']
      .some((value) => value.toLowerCase().includes(keyword)),
  );
});

const groups = computed(() => groupByDay(filtered.value, (conversation) => conversation.updatedAt));

function select(id: string): void {
  pendingDeleteId.value = null;
  emit('select', id);
}

function confirmDelete(id: string): void {
  pendingDeleteId.value = null;
  emit('delete', id);
}
</script>

<template>
  <aside class="dn-shelf" :class="{ open }" aria-label="历史货架" @keydown.esc="emit('close')">
    <div class="dn-shelf-head">
      <span class="dn-shelf-title">对话</span>
      <button class="dn-btn dn-btn--icon dn-btn--sm" type="button" title="收起" aria-label="收起历史对话" @click="emit('close')">
        <AppIcon name="close" :size="16" />
      </button>
    </div>

    <div class="dn-shelf-search">
      <input ref="searchInput" v-model="query" type="search" placeholder="搜索对话" aria-label="搜索对话" />
    </div>

    <nav class="dn-shelf-list" aria-label="历史对话">
      <template v-if="booting && conversations.length === 0">
        <div v-for="n in 4" :key="n" class="dn-skeleton dn-shelf-skeleton"></div>
      </template>

      <div v-else-if="conversations.length === 0" class="dn-shelf-empty">
        还没有对话
        <div><button class="dn-btn dn-btn--sm" type="button" @click="emit('new-chat')">开始新对话</button></div>
      </div>

      <div v-else-if="filtered.length === 0" class="dn-shelf-empty">没有匹配的对话</div>

      <template v-for="group in groups" :key="group.bucket">
        <div class="dn-shelf-group">{{ group.label }}</div>
        <div
          v-for="conversation in group.items"
          :key="conversation.id"
          class="dn-shelf-row"
          :class="{ active: conversation.id === currentId }"
        >
          <div v-if="pendingDeleteId === conversation.id" class="dn-shelf-confirm">
            <span>删除这段对话？</span>
            <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="pendingDeleteId = null">取消</button>
            <button class="dn-btn dn-btn--danger dn-btn--sm" type="button" @click="confirmDelete(conversation.id)">删除</button>
          </div>
          <template v-else>
            <button
              class="dn-shelf-row-main"
              type="button"
              :aria-current="conversation.id === currentId ? 'true' : undefined"
              @click="select(conversation.id)"
            >
              <span class="dn-shelf-row-title">{{ conversation.title || '新对话' }}</span>
              <span class="dn-shelf-row-meta">
                {{ conversation.lastMessage || '还没有消息' }}
                <span class="dn-shelf-row-time">{{ timeAgo(conversation.updatedAt) }}</span>
              </span>
            </button>
            <button
              class="dn-shelf-del"
              type="button"
              title="删除对话"
              aria-label="删除对话"
              @click.stop="pendingDeleteId = conversation.id"
            >
              <AppIcon name="trash" :size="15" />
            </button>
          </template>
        </div>
      </template>
    </nav>

    <div v-if="limitReached" class="dn-shelf-limit">仅显示最近 200 条对话</div>

    <div class="dn-shelf-foot">
      <a href="https://dounai.chat" target="_blank" rel="noopener">dounai.chat</a>
      <a href="https://beian.miit.gov.cn/" target="_blank" rel="noopener">鲁ICP备2025139430号-3</a>
    </div>
  </aside>
</template>
