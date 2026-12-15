<script setup lang="ts">
import { computed } from 'vue';
import BrandMark from '../shared/BrandMark.vue';
import AppIcon from '../shared/AppIcon.vue';
import { themeLabel, type Theme } from '../../utils/theme';
import type { CurrentUser } from '../../api';
import type { IconName } from '../shared/icons';

const props = defineProps<{ shelfOpen: boolean; theme: Theme; user: CurrentUser | null }>();

defineEmits<{
  'new-chat': [];
  'toggle-shelf': [];
  'toggle-theme': [];
  'toggle-user-menu': [];
}>();

const themeIcon = computed<IconName>(() => {
  if (props.theme === 'auto') return 'auto';
  return props.theme === 'light' ? 'sun' : 'moon';
});

const userInitial = computed(() => (props.user?.nickname || props.user?.username || 'U').slice(0, 1).toUpperCase());
</script>

<template>
  <aside class="dn-rail" aria-label="主导航">
    <div class="dn-rail-brand">
      <BrandMark :size="34" label="豆奶" />
    </div>

    <button class="dn-rail-btn" type="button" title="新对话" aria-label="新对话" @click="$emit('new-chat')">
      <AppIcon name="plus" :size="21" />
    </button>
    <button
      class="dn-rail-btn"
      :class="{ active: shelfOpen }"
      type="button"
      title="历史对话"
      aria-label="历史对话"
      :aria-pressed="shelfOpen"
      @click="$emit('toggle-shelf')"
    >
      <AppIcon name="history" :size="20" />
    </button>

    <div class="dn-rail-spacer"></div>

    <button
      v-if="user"
      class="dn-rail-user"
      type="button"
      :title="user.nickname"
      aria-label="个人信息"
      @click="$emit('toggle-user-menu')"
    >
      <img v-if="user.avatarUrl" :src="user.avatarUrl" alt="" referrerpolicy="no-referrer" />
      <span v-else aria-hidden="true">{{ userInitial }}</span>
    </button>

    <button
      class="dn-rail-btn"
      type="button"
      :title="'主题：' + themeLabel(theme)"
      :aria-label="'主题：' + themeLabel(theme)"
      @click="$emit('toggle-theme')"
    >
      <AppIcon :name="themeIcon" :size="19" />
    </button>
  </aside>
</template>

<style scoped>
.dn-rail-user {
  width: 34px;
  height: 34px;
  border: 0;
  padding: 0;
  border-radius: 999px;
  overflow: hidden;
  cursor: pointer;
  background: transparent;
  box-shadow: inset 0 0 0 1px rgba(125, 125, 125, 0.25);
}

.dn-rail-user img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.dn-rail-user span {
  width: 100%;
  height: 100%;
  display: grid;
  place-items: center;
  background: var(--dn-accent, #d9557e);
  color: #fff;
  font-size: 14px;
  font-weight: 650;
}
</style>
