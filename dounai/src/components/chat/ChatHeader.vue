<script setup lang="ts">
import { computed } from 'vue';
import AppIcon from '../shared/AppIcon.vue';
import ModelPicker from './ModelPicker.vue';
import { themeLabel, type Theme } from '../../utils/theme';
import type { IconName } from '../shared/icons';
import { logout, type CurrentUser, type ModelOption } from '../../api';

const props = defineProps<{
  model: string;
  models: ModelOption[];
  streaming: boolean;
  theme: Theme;
  atBottom: boolean;
  hasMessages: boolean;
  user: CurrentUser | null;
}>();

defineEmits<{
  'select-model': [alias: string];
  'toggle-theme': [];
  'scroll-to-bottom': [];
  'open-shelf': [];
}>();

const themeIcon = computed<IconName>(() => {
  if (props.theme === 'auto') return 'auto';
  return props.theme === 'light' ? 'sun' : 'moon';
});
</script>

<template>
  <header class="dn-chat-header">
    <button
      class="dn-btn dn-btn--icon dn-header-menu"
      type="button"
      title="历史对话"
      aria-label="打开历史对话"
      @click="$emit('open-shelf')"
    >
      <AppIcon name="menu" :size="20" />
    </button>

    <ModelPicker :model="model" :models="models" @select="$emit('select-model', $event)" />

    <div class="dn-header-spacer"></div>

    <div v-if="streaming" class="dn-header-status" role="status">
      <span class="dn-dot dn-dot--pending" aria-hidden="true"></span>
      <span>正在回复</span>
    </div>

    <button
      v-if="hasMessages && !atBottom"
      class="dn-back-latest"
      type="button"
      @click="$emit('scroll-to-bottom')"
    >
      <AppIcon name="arrow-down" :size="14" />
      回到最新
    </button>

    <div v-if="user" class="dn-user-chip" :title="user.sub">
      <img
        v-if="user.avatarUrl"
        class="dn-user-avatar"
        :src="user.avatarUrl"
        alt=""
        referrerpolicy="no-referrer"
      />
      <span v-else class="dn-user-avatar dn-user-avatar--fallback" aria-hidden="true">
        {{ user.nickname.slice(0, 1) }}
      </span>
      <span class="dn-user-name">{{ user.nickname }}</span>
      <button class="dn-user-logout" type="button" title="退出登录" @click="logout()">退出</button>
    </div>

    <button
      class="dn-btn dn-btn--icon dn-header-theme"
      type="button"
      :title="'主题：' + themeLabel(theme)"
      :aria-label="'主题：' + themeLabel(theme)"
      @click="$emit('toggle-theme')"
    >
      <AppIcon :name="themeIcon" :size="18" />
    </button>
  </header>
</template>

<style scoped>
.dn-user-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px 4px 4px;
  border-radius: 999px;
  border: 1px solid var(--dn-border, rgba(0, 0, 0, 0.12));
  max-width: 220px;
}

.dn-user-avatar {
  width: 26px;
  height: 26px;
  border-radius: 999px;
  object-fit: cover;
  flex: none;
}

.dn-user-avatar--fallback {
  display: inline-grid;
  place-items: center;
  background: var(--dn-accent, #d9557e);
  color: #fff;
  font-size: 13px;
  font-weight: 600;
}

.dn-user-name {
  font-size: 13px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.dn-user-logout {
  border: none;
  background: transparent;
  color: inherit;
  opacity: 0.65;
  font-size: 12px;
  cursor: pointer;
  padding: 2px 4px;
}

.dn-user-logout:hover {
  opacity: 1;
}
</style>
