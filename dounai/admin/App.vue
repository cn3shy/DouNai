<script setup lang="ts">
import { ref } from 'vue';
import ChatView from './components/ChatView.vue';
import Login from './components/Login.vue';
import RequestSearchDrawer from './components/RequestSearchDrawer.vue';
import RequestTimeline from './components/RequestTimeline.vue';
import SettingsDrawer from './components/SettingsDrawer.vue';
import ThreadList from './components/ThreadList.vue';
import UsageBand from './components/UsageBand.vue';
import UsageView from './components/UsageView.vue';
import { logout, selectThread, state } from './store';

const statsOpen = ref(false);
const settingsOpen = ref(false);
const searchOpen = ref(false);

async function openThread(id: string): Promise<void> {
  searchOpen.value = false;
  await selectThread(id);
}

async function exitApp(): Promise<void> {
  await logout();
}
</script>

<template>
  <div v-if="state.booting" class="boot">加载中…</div>
  <Login v-else-if="!state.authed" />
  <div v-else class="workspace">
    <header class="workspace-head">
      <div class="brand"><span class="logo-dot"></span>Dounai</div>
      <UsageBand
        :open="statsOpen"
        @update:open="statsOpen = $event"
        @open-search="searchOpen = true"
      />
      <div class="workspace-actions">
        <button class="topbar-pill" title="设置" @click="settingsOpen = true">⚙ 设置</button>
        <button class="topbar-pill" title="退出登录" @click="exitApp">⏻</button>
      </div>
    </header>

    <section v-if="statsOpen" class="stats-panel">
      <UsageView />
    </section>

    <div class="workspace-body">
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
        <div v-if="state.detail" class="conversation-pane">
          <ChatView :detail="state.detail" />
          <RequestTimeline :requests="state.detail.requests ?? []" />
        </div>
        <div v-else class="empty">
          <h2>选择一条会话查看记录</h2>
          <p>
            豆奶页与 <code>/v1</code> 网关的对话都会归并到会话记录里，可查看、拉黑或删除。
          </p>
        </div>
      </main>
    </div>
  </div>

  <SettingsDrawer v-if="settingsOpen" @close="settingsOpen = false" />
  <RequestSearchDrawer
    v-if="searchOpen"
    @close="searchOpen = false"
    @open-thread="openThread"
  />
</template>
