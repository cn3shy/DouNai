<script setup lang="ts">
import { ref } from 'vue';
import ChatView from './components/ChatView.vue';
import Launchpad from './components/Launchpad.vue';
import Login from './components/Login.vue';
import RequestMonitor from './components/RequestMonitor.vue';
import SettingsPanel from './components/SettingsPanel.vue';
import ThreadList from './components/ThreadList.vue';
import UsageView from './components/UsageView.vue';
import { logout, selectThread, state } from './store';

export type View = 'launchpad' | 'chat' | 'requests' | 'usage' | 'settings';

const view = ref<View>('launchpad');

const viewTitles: Record<View, string> = {
  launchpad: '工作台',
  chat: '会话记录',
  requests: '请求监控',
  usage: '用量统计',
  settings: '设置',
};

/** 从会话列表或请求监控打开某个会话，并切到会话视图。 */
function openThread(id: string): void {
  view.value = 'chat';
  void selectThread(id);
}

async function exitApp(): Promise<void> {
  await logout();
  view.value = 'launchpad';
}
</script>

<template>
  <div v-if="state.booting" class="boot">加载中…</div>
  <Login v-else-if="!state.authed" />
  <div v-else class="workspace">
    <header v-if="view !== 'launchpad'" class="topbar">
      <button class="topbar-home" title="返回工作台" @click="view = 'launchpad'">
        <span class="logo-dot"></span>Dounai
      </button>
      <div class="topbar-title">{{ viewTitles[view] }}</div>
      <div class="topbar-actions">
        <button class="topbar-pill" title="工作台" @click="view = 'launchpad'">⊞ 工作台</button>
        <button class="topbar-pill" title="退出登录" @click="exitApp">⏻</button>
      </div>
    </header>

    <Launchpad v-if="view === 'launchpad'" @open="view = $event" />

    <div v-else-if="view === 'chat'" class="chat-layout">
      <aside class="sidebar">
        <div class="sidebar-head">
          <div class="logo"><span class="logo-dot"></span>会话</div>
        </div>
        <ThreadList
          :threads="state.threads"
          :selected-id="state.selectedId"
          @select="openThread"
        />
      </aside>
      <main class="main">
        <ChatView v-if="state.detail" :detail="state.detail" />
        <div v-else class="empty">
          <h2>选择一条会话查看记录</h2>
          <p>
            豆奶页与 <code>/v1</code> 网关的对话都会归并到会话记录里，可查看、拉黑或删除。
          </p>
        </div>
      </main>
    </div>

    <main v-else-if="view === 'requests'" class="page-main">
      <RequestMonitor @open-thread="openThread" />
    </main>

    <main v-else-if="view === 'usage'" class="page-main">
      <UsageView />
    </main>

    <main v-else-if="view === 'settings'" class="page-main">
      <SettingsPanel />
    </main>
  </div>
</template>
