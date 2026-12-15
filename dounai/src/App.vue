<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import AppRail from './components/chat/AppRail.vue';
import ChatHeader from './components/chat/ChatHeader.vue';
import Composer from './components/chat/Composer.vue';
import Conversation from './components/chat/Conversation.vue';
import HistoryShelf from './components/chat/HistoryShelf.vue';
import Toast from './components/chat/Toast.vue';
import Welcome from './components/chat/Welcome.vue';
import {
  currentConversation,
  deleteConversation,
  newChat,
  notice,
  noticeKind,
  regenerate,
  selectConversation,
  selectModel,
  send,
  setShelfOpen,
  state,
  stop,
  toggleShelf,
  toggleWebSearch,
} from './store';
import { fetchCurrentUser, loginRedirect, type CurrentUser } from './api';
import { useTheme } from './utils/theme';
import type { PendingImage } from './types';

const { theme, cycleTheme } = useTheme();

/** ShyID 登录用户；null = 未登录（onMounted 里会跳转登录）。 */
const user = ref<CurrentUser | null>(null);

const mobile = ref(window.matchMedia('(max-width: 860px)').matches);
const mobileShelfOpen = ref(false);
const atBottom = ref(true);
const composer = ref<InstanceType<typeof Composer> | null>(null);
const conversation = ref<InstanceType<typeof Conversation> | null>(null);

const shelfVisible = computed(() => (mobile.value ? mobileShelfOpen.value : state.shelfOpen));
const hasMessages = computed(() => (currentConversation.value?.messages.length ?? 0) > 0);

let mediaQuery: MediaQueryList | null = null;

function syncMobile(): void {
  mobile.value = mediaQuery?.matches ?? false;
  if (!mobile.value) mobileShelfOpen.value = false;
}

function onMenu(): void {
  if (mobile.value) mobileShelfOpen.value = !mobileShelfOpen.value;
  else toggleShelf();
}

function closeShelf(): void {
  if (mobile.value) mobileShelfOpen.value = false;
  else setShelfOpen(false);
}

function onNewChat(): void {
  newChat();
  mobileShelfOpen.value = false;
}

function onSelect(id: string): void {
  void selectConversation(id);
  mobileShelfOpen.value = false;
}

function onDelete(id: string): void {
  void deleteConversation(id);
}

function onScrollToBottom(): void {
  conversation.value?.scrollToBottom();
}

function onAtBottomChange(value: boolean): void {
  atBottom.value = value;
}

async function onSend(text: string, images: PendingImage[]): Promise<void> {
  const ok = await send(text, images);
  if (!ok) composer.value?.fill(text);
}

function onFill(text: string): void {
  composer.value?.fill(text);
}

onMounted(async () => {
  const current = await fetchCurrentUser();
  if (current === null) {
    // 未登录不准聊天：整页跳 ShyID 授权页
    loginRedirect();
    return;
  }
  user.value = current;
  mediaQuery = window.matchMedia('(max-width: 860px)');
  syncMobile();
  mediaQuery.addEventListener('change', syncMobile);
  setTimeout(() => composer.value?.focus(), 100);
});

onBeforeUnmount(() => {
  mediaQuery?.removeEventListener('change', syncMobile);
});
</script>

<template>
  <div class="dn-app-shell">
    <a class="dn-skip-link" href="#dn-main-content">跳到对话</a>

    <AppRail
      :shelf-open="state.shelfOpen"
      :theme="theme"
      @new-chat="onNewChat"
      @toggle-shelf="toggleShelf"
      @toggle-theme="cycleTheme"
    />

    <HistoryShelf
      :conversations="state.conversations"
      :current-id="state.currentId"
      :open="shelfVisible"
      :limit-reached="state.conversationLimitReached"
      :booting="state.booting"
      @select="onSelect"
      @delete="onDelete"
      @close="closeShelf"
      @new-chat="onNewChat"
    />

    <div v-if="mobile && mobileShelfOpen" class="dn-scrim" @click="mobileShelfOpen = false"></div>

    <main id="dn-main-content" class="dn-main" tabindex="-1">
      <ChatHeader
        :model="state.model"
        :models="state.models"
        :streaming="state.streaming"
        :theme="theme"
        :at-bottom="atBottom"
        :has-messages="hasMessages"
        :user="user"
        @select-model="selectModel"
        @toggle-theme="cycleTheme"
        @scroll-to-bottom="onScrollToBottom"
        @open-shelf="onMenu"
      />

      <Welcome v-if="!hasMessages" @fill="onFill" />
      <Conversation
        v-else
        ref="conversation"
        :messages="currentConversation?.messages ?? []"
        :streaming="state.streaming"
        @regenerate="regenerate"
        @at-bottom-change="onAtBottomChange"
      />

      <Composer
        ref="composer"
        :streaming="state.streaming"
        :web-search="state.webSearch"
        :web-search-available="state.webSearchAvailable"
        @send="onSend"
        @stop="stop"
        @toggle-web-search="toggleWebSearch"
      />
    </main>

    <Toast :message="notice" :kind="noticeKind" />
  </div>
</template>
