<script setup lang="ts">
import AppIcon from '../../../src/components/shared/AppIcon.vue';

withDefaults(defineProps<{ title: string; status?: string }>(), { status: '' });
defineEmits<{ 'open-search': [] }>();
</script>

<template>
  <header class="dn-topstrip">
    <h1>{{ title }}</h1>
    <span v-if="status !== ''" class="dn-topstrip-status">{{ status }}</span>
    <div class="dn-topstrip-actions">
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" title="搜索（Ctrl/⌘ K）" @click="$emit('open-search')">
        <AppIcon name="search" :size="15" />
        搜索
        <span class="dn-kbd">⌘K</span>
      </button>
    </div>
  </header>
</template>
