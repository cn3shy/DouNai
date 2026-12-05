<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue';
import AdminRail from './components/shell/AdminRail.vue';
import CommandPalette from './components/shell/CommandPalette.vue';
import TopStrip from './components/shell/TopStrip.vue';
import LoginView from './views/LoginView.vue';
import RequestsView from './views/RequestsView.vue';
import SettingsView from './views/SettingsView.vue';
import ThreadsView from './views/ThreadsView.vue';
import UsageView from './views/UsageView.vue';
import { setUnauthorizedHandler } from './api';
import { applyRoute, parseHash, navigate, routeTitle } from './router';
import { logout, state } from './store';
import { useTheme } from '../src/utils/theme';
import type { AdminView } from './types';

const { theme, cycleTheme } = useTheme();
const paletteOpen = ref(false);
let routeApplied = false;

const viewComponents: Record<AdminView, Component> = {
  threads: ThreadsView,
  requests: RequestsView,
  usage: UsageView,
  settings: SettingsView,
};

const viewComponent = computed(() => viewComponents[state.view]);
const title = computed(() => routeTitle(state.view));

function currentRouteReady(): void {
  if (!state.authed || state.booting || routeApplied) return;
  routeApplied = true;
  if (location.hash === '') history.replaceState(null, '', '#/threads');
  void applyRoute(parseHash(location.hash));
}

watch(() => [state.authed, state.booting], currentRouteReady, { immediate: true });

function onPopState(): void {
  paletteOpen.value = false;
  if (state.authed) void applyRoute(parseHash(location.hash));
}

function onKeydown(event: KeyboardEvent): void {
  if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === 'k') {
    if (!state.authed) return;
    event.preventDefault();
    paletteOpen.value = !paletteOpen.value;
    return;
  }
  if (event.key === 'Escape' && paletteOpen.value) paletteOpen.value = false;
}

function onUnauthorized(): void {
  state.authed = false;
  state.loginError = '会话已过期，请重新登录';
  state.selectedId = null;
  state.detail = null;
  paletteOpen.value = false;
  routeApplied = false;
}

function onNavigate(view: AdminView): void {
  paletteOpen.value = false;
  navigate(view);
}

function onOpenThread(id: string): void {
  paletteOpen.value = false;
  navigate('threads', id);
}

async function onLogout(): Promise<void> {
  await logout();
  paletteOpen.value = false;
  routeApplied = false;
  history.replaceState(null, '', '#/threads');
}

function onHome(): void {
  window.location.href = '/';
}

onMounted(() => {
  setUnauthorizedHandler(onUnauthorized);
  window.addEventListener('popstate', onPopState);
  document.addEventListener('keydown', onKeydown);
});

onBeforeUnmount(() => {
  setUnauthorizedHandler(null);
  window.removeEventListener('popstate', onPopState);
  document.removeEventListener('keydown', onKeydown);
});
</script>

<template>
  <div v-if="state.booting" class="dn-boot">加载中…</div>
  <LoginView v-else-if="!state.authed" />

  <div v-else class="dn-admin">
    <AdminRail
      :view="state.view"
      :theme="theme"
      @navigate="onNavigate"
      @toggle-theme="cycleTheme"
      @home="onHome"
      @logout="onLogout"
    />

    <div class="dn-admin-main">
      <TopStrip :title="title" :status="state.statusText" @open-search="paletteOpen = true" />
      <div class="dn-admin-view">
        <component :is="viewComponent" />
      </div>
    </div>

    <CommandPalette
      :open="paletteOpen"
      :threads="state.threads"
      @close="paletteOpen = false"
      @navigate="onNavigate"
      @open-thread="onOpenThread"
    />
  </div>
</template>
