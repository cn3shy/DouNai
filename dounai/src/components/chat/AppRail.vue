<script setup lang="ts">
import { computed } from 'vue';
import BrandMark from '../shared/BrandMark.vue';
import AppIcon from '../shared/AppIcon.vue';
import { themeLabel, type Theme } from '../../utils/theme';
import type { IconName } from '../shared/icons';

const props = defineProps<{ shelfOpen: boolean; theme: Theme }>();

defineEmits<{
  'new-chat': [];
  'toggle-shelf': [];
  'toggle-theme': [];
}>();

const themeIcon = computed<IconName>(() => {
  if (props.theme === 'auto') return 'auto';
  return props.theme === 'light' ? 'sun' : 'moon';
});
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
