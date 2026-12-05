<script setup lang="ts">
import { computed } from 'vue';
import BrandMark from '../../../src/components/shared/BrandMark.vue';
import AppIcon from '../../../src/components/shared/AppIcon.vue';
import type { IconName } from '../../../src/components/shared/icons';
import { themeLabel, type Theme } from '../../../src/utils/theme';
import type { AdminView } from '../../types';

const props = defineProps<{ view: AdminView; theme: Theme }>();

defineEmits<{
  navigate: [view: AdminView];
  'toggle-theme': [];
  home: [];
  logout: [];
}>();

const items: Array<{ view: AdminView; label: string; icon: IconName }> = [
  { view: 'threads', label: '会话', icon: 'list' },
  { view: 'requests', label: '请求', icon: 'activity' },
  { view: 'usage', label: '用量', icon: 'chart' },
  { view: 'settings', label: '设置', icon: 'settings' },
];

const themeIcon = computed<IconName>(() => {
  if (props.theme === 'auto') return 'auto';
  return props.theme === 'light' ? 'sun' : 'moon';
});
</script>

<template>
  <aside class="dn-admin-rail" aria-label="操作台导航">
    <div class="dn-admin-brand">
      <BrandMark :size="32" />
      <span class="dn-admin-brand-text">后场</span>
    </div>

    <nav class="dn-admin-nav" aria-label="主导航">
      <button
        v-for="item in items"
        :key="item.view"
        class="dn-admin-nav-item"
        :class="{ active: view === item.view }"
        type="button"
        :aria-current="view === item.view ? 'page' : undefined"
        :title="item.label"
        @click="$emit('navigate', item.view)"
      >
        <AppIcon :name="item.icon" :size="20" />
        <span>{{ item.label }}</span>
      </button>
    </nav>

    <div class="dn-admin-rail-spacer"></div>

    <div class="dn-admin-rail-foot">
      <button class="dn-admin-nav-item" type="button" title="回到豆奶页" @click="$emit('home')">
        <AppIcon name="home" :size="18" />
        <span>豆奶页</span>
      </button>
      <button
        class="dn-admin-nav-item"
        type="button"
        :title="'主题：' + themeLabel(theme)"
        :aria-label="'主题：' + themeLabel(theme)"
        @click="$emit('toggle-theme')"
      >
        <AppIcon :name="themeIcon" :size="18" />
        <span>{{ themeLabel(theme) }}</span>
      </button>
      <button class="dn-admin-nav-item" type="button" title="退出登录" @click="$emit('logout')">
        <AppIcon name="power" :size="18" />
        <span>退出</span>
      </button>
    </div>
  </aside>
</template>
