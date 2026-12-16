<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import AppRail from './components/chat/AppRail.vue';
import ChatHeader from './components/chat/ChatHeader.vue';
import Composer from './components/chat/Composer.vue';
import Conversation from './components/chat/Conversation.vue';
import HistoryShelf from './components/chat/HistoryShelf.vue';
import Toast from './components/chat/Toast.vue';
import Welcome from './components/chat/Welcome.vue';
import BrandMark from './components/shared/BrandMark.vue';
import {
  currentConversation,
  deleteConversation,
  newChat,
  notify,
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
import { fetchCurrentUser, loginRedirect, logout, type CurrentUser } from './api';
import { useTheme } from './utils/theme';
import type { PendingImage } from './types';

const { theme, cycleTheme } = useTheme();

type AuthState = 'loading' | 'anonymous' | 'authenticated';

const user = ref<CurrentUser | null>(null);
const authState = ref<AuthState>('loading');
const userMenuOpen = ref(false);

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

function onLogout(): void {
  userMenuOpen.value = false;
  void logout();
}

function goAdmin(): void {
  userMenuOpen.value = false;
  window.location.href = '/admin';
}

onMounted(async () => {
  const url = new URL(window.location.href);
  const authError = url.searchParams.get('auth_error');
  let shouldCleanUrl = false;
  if (authError) {
    notify(authError, 'danger');
    url.searchParams.delete('auth_error');
    shouldCleanUrl = true;
  }
  if (url.searchParams.get('admin_denied') === '1') {
    notify('ShyID 身份不是 Admin，无法进入后场', 'danger');
    url.searchParams.delete('admin_denied');
    shouldCleanUrl = true;
  }
  if (shouldCleanUrl) {
    window.history.replaceState({}, '', url.pathname + url.search);
  }

  const current = await fetchCurrentUser();
  if (current === null) {
    // 登录必须由用户主动发起，未登录只显示登录门。
    authState.value = 'anonymous';
    return;
  }
  user.value = current;
  authState.value = 'authenticated';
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
  <div v-if="authState !== 'authenticated'" class="dn-login-gate">
    <section class="dn-login-card" aria-labelledby="dn-login-title">
      <BrandMark :size="52" />
      <p class="dn-login-kicker">DouNai · Shy港</p>
      <h1 id="dn-login-title">登录后使用豆奶</h1>
      <p class="dn-login-desc">
        豆奶已接入 ShyID 统一身份。只有当前应用的成员可以登录，未登录不能聊天。
      </p>
      <button
        class="dn-login-btn"
        type="button"
        :disabled="authState === 'loading'"
        @click="loginRedirect()"
      >
        {{ authState === 'loading' ? '正在检查登录状态…' : '使用 ShyID 登录' }}
      </button>
      <p class="dn-login-hint">点击按钮才会跳转 ShyID，不会自动登录。</p>
    </section>
  </div>

  <div v-else class="dn-app-shell">
    <a class="dn-skip-link" href="#dn-main-content">跳到对话</a>

    <AppRail
      :shelf-open="state.shelfOpen"
      :theme="theme"
      :user="user"
      @new-chat="onNewChat"
      @toggle-shelf="toggleShelf"
      @toggle-theme="cycleTheme"
      @toggle-user-menu="userMenuOpen = !userMenuOpen"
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
        :user="null"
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
        :sender="user"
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

    <div v-if="userMenuOpen" class="dn-user-scrim" @click="userMenuOpen = false">
      <section v-if="user" class="dn-user-card" @click.stop>
        <div class="dn-user-card-head">
          <img
            v-if="user.avatarUrl"
            class="dn-user-card-avatar"
            :src="user.avatarUrl"
            alt=""
            referrerpolicy="no-referrer"
          />
          <span v-else class="dn-user-card-avatar dn-user-card-avatar--fallback">
            {{ (user.nickname || user.username || 'U').slice(0, 1).toUpperCase() }}
          </span>
          <div class="dn-user-card-copy">
            <strong>{{ user.nickname || user.username || 'Shy友' }}</strong>
            <span>@{{ user.username || user.sub }}</span>
          </div>
        </div>

        <div class="dn-user-role-row">
          <span v-for="role in user.roles" :key="role" class="dn-user-role">{{ role }}</span>
        </div>

        <div class="dn-user-card-actions">
          <button v-if="user.isAdmin" class="dn-user-action" type="button" @click="goAdmin">
            进入后场
          </button>
          <button class="dn-user-action dn-user-action--danger" type="button" @click="onLogout">
            退出登录
          </button>
        </div>
      </section>
    </div>

    <Toast :message="notice" :kind="noticeKind" />
  </div>
</template>

<style scoped>
.dn-login-gate {
  min-height: 100vh;
  display: grid;
  place-items: center;
  padding: 24px;
  background:
    radial-gradient(circle at 18% 12%, rgba(217, 85, 126, .12), transparent 34%),
    radial-gradient(circle at 82% 88%, rgba(120, 78, 205, .08), transparent 32%),
    var(--dn-bg, #f6f2f3);
}

.dn-login-card {
  width: min(460px, 100%);
  padding: 34px;
  border: 1px solid rgba(255, 255, 255, .7);
  border-radius: 22px;
  background: rgba(255, 255, 255, .92);
  box-shadow: 0 24px 80px rgba(31, 25, 33, .12);
  backdrop-filter: blur(18px);
  text-align: center;
}

.dn-login-kicker {
  margin: 18px 0 0;
  color: var(--dn-accent, #d9557e);
  font-size: 12px;
  font-weight: 700;
  letter-spacing: .08em;
}

.dn-login-card h1 {
  margin: 5px 0 0;
  font-size: 26px;
  line-height: 1.2;
}

.dn-login-desc {
  margin: 12px auto 22px;
  max-width: 360px;
  color: var(--dn-muted, #6b7280);
  font-size: 13px;
}

.dn-login-btn {
  width: 100%;
  min-height: 46px;
  border: 0;
  border-radius: 13px;
  background: var(--dn-accent, #d9557e);
  color: #fff;
  font-size: 15px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 10px 24px rgba(217, 85, 126, .22);
}

.dn-login-btn:disabled { opacity: .65; cursor: not-allowed; }
.dn-login-hint {
  margin: 12px 0 0;
  color: var(--dn-muted, #6b7280);
  font-size: 12px;
}

.dn-user-scrim {
  position: fixed;
  inset: 0;
  z-index: 70;
  background: rgba(15, 18, 24, .24);
  display: grid;
  place-items: center;
  padding: 20px;
}

.dn-user-card {
  width: min(360px, 100%);
  padding: 22px;
  border: 1px solid rgba(255, 255, 255, .7);
  border-radius: 20px;
  background: rgba(255, 255, 255, .94);
  box-shadow: 0 24px 80px rgba(15, 18, 24, .18);
}

.dn-user-card-head {
  display: flex;
  align-items: center;
  gap: 14px;
}

.dn-user-card-avatar {
  width: 54px;
  height: 54px;
  border-radius: 999px;
  object-fit: cover;
}

.dn-user-card-avatar--fallback {
  display: grid;
  place-items: center;
  background: var(--dn-accent, #d9557e);
  color: #fff;
  font-size: 21px;
  font-weight: 700;
}

.dn-user-card-copy {
  display: grid;
  gap: 3px;
  min-width: 0;
}

.dn-user-card-copy strong { overflow-wrap: anywhere; }
.dn-user-card-copy span { color: var(--dn-muted, #6b7280); font-size: 12px; }

.dn-user-role-row { display: flex; flex-wrap: wrap; gap: 6px; margin-top: 16px; }
.dn-user-role {
  padding: 4px 9px;
  border: 1px solid rgba(217, 85, 126, .2);
  border-radius: 999px;
  background: rgba(217, 85, 126, .08);
  color: var(--dn-accent, #d9557e);
  font-size: 11px;
  font-weight: 650;
}

.dn-user-card-actions {
  display: grid;
  gap: 9px;
  margin-top: 20px;
}

.dn-user-action {
  min-height: 42px;
  border: 1px solid var(--dn-border, #e5e7eb);
  border-radius: 12px;
  background: transparent;
  color: inherit;
  font: inherit;
  font-weight: 650;
  cursor: pointer;
}

.dn-user-action--danger {
  color: #b42318;
  border-color: rgba(180, 35, 24, .24);
}

@media (max-width: 420px) {
  .dn-login-card { padding: 24px; }
}
</style>
