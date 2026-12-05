<script setup lang="ts">
import { computed } from 'vue';
import AppIcon from '../shared/AppIcon.vue';
import ModelPicker from './ModelPicker.vue';
import { themeLabel, type Theme } from '../../utils/theme';
import type { IconName } from '../shared/icons';
import type { ModelOption } from '../../api';

const props = defineProps<{
  model: string;
  models: ModelOption[];
  streaming: boolean;
  theme: Theme;
  atBottom: boolean;
  hasMessages: boolean;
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
