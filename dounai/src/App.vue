<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import ChatComposer from './components/ChatComposer.vue';
import ChatMessages from './components/ChatMessages.vue';
import Sidebar from './components/Sidebar.vue';
import TopBar from './components/TopBar.vue';
import WelcomeScreen from './components/WelcomeScreen.vue';
import {
  currentConversation,
  deleteConversation,
  initConversations,
  newChat,
  regenerate,
  selectConversation,
  selectModel,
  send,
  state,
  stop,
  toggleWebSearch,
} from './store';

const sidebarOpen = ref(false);
const collapsed = ref(readCollapsed());
const composer = ref<InstanceType<typeof ChatComposer> | null>(null);
const hasMessages = computed(() => (currentConversation.value?.messages.length ?? 0) > 0);

const LS_SIDEBAR_COLLAPSED = 'dounai.sidebarCollapsed';

function readCollapsed(): boolean {
  try {
    return localStorage.getItem(LS_SIDEBAR_COLLAPSED) === '1';
  } catch {
    return false;
  }
}

function setCollapsed(value: boolean): void {
  collapsed.value = value;
  try {
    localStorage.setItem(LS_SIDEBAR_COLLAPSED, value ? '1' : '0');
  } catch {
    /* 隐私模式等场景下不可写，忽略 */
  }
}

/** 桌面端切换侧栏收起；窄屏仍然打开抽屉。 */
function onMenu(): void {
  if (window.matchMedia('(max-width: 860px)').matches) sidebarOpen.value = true;
  else setCollapsed(!collapsed.value);
}

onMounted(() => {
  void initConversations();
  setTimeout(() => composer.value?.focus(), 100);
});

function onNewChat(): void {
  newChat();
  sidebarOpen.value = false;
}

function onSelect(id: string): void {
  selectConversation(id);
  sidebarOpen.value = false;
}

function onDelete(id: string): void {
  deleteConversation(id);
}

async function onSend(text: string, images: import('./types').PendingImage[]): Promise<void> {
  const ok = await send(text, images);
  if (!ok) composer.value?.fill(text);
}

function onFill(text: string): void {
  composer.value?.fill(text);
}
</script>

<template>
  <div class="app" :class="{ 'sidebar-collapsed': collapsed }">
    <div class="backdrop" :class="{ show: sidebarOpen }" @click="sidebarOpen = false"></div>

    <Sidebar
      :conversations="state.conversations"
      :current-id="state.currentId"
      :open="sidebarOpen"
      :collapsed="collapsed"
      @new-chat="onNewChat"
      @select="onSelect"
      @delete="onDelete"
      @collapse="setCollapsed(true)"
    />

    <main class="main">
      <TopBar
        :model="state.model"
        :models="state.models"
        @menu="onMenu"
        @select-model="selectModel"
      />

      <WelcomeScreen v-if="!hasMessages" @fill="onFill" />
      <ChatMessages
        v-else
        :messages="currentConversation?.messages ?? []"
        :streaming="state.streaming"
        @regenerate="regenerate"
      />

      <ChatComposer
        ref="composer"
        :streaming="state.streaming"
        :web-search="state.webSearch"
        :web-search-available="state.webSearchAvailable"
        @send="onSend"
        @stop="stop"
        @toggle-web-search="toggleWebSearch"
      />
    </main>

    <Transition name="toast-fade">
      <div v-if="state.notice" class="toast">{{ state.notice }}</div>
    </Transition>
  </div>
</template>

<style scoped>
.toast {
  position: fixed;
  left: 50%;
  bottom: 120px;
  transform: translateX(-50%);
  background: rgba(28, 28, 34, 0.92);
  color: #fff;
  padding: 8px 18px;
  border-radius: 10px;
  font-size: 13px;
  z-index: 80;
  pointer-events: none;
  white-space: nowrap;
}

.toast-fade-enter-active,
.toast-fade-leave-active {
  transition: opacity 0.2s ease;
}

.toast-fade-enter-from,
.toast-fade-leave-to {
  opacity: 0;
}
</style>
