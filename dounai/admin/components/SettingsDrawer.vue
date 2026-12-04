<script setup lang="ts">
import SettingsPanel from './SettingsPanel.vue';

defineEmits<{ close: [] }>();
</script>

<template>
  <div class="drawer-backdrop" @click="$emit('close')"></div>
  <aside class="drawer-panel settings-drawer">
    <header class="drawer-head">
      <h2>设置</h2>
      <button class="ghost-btn small" @click="$emit('close')">关闭</button>
    </header>
    <div class="drawer-scroll">
      <SettingsPanel />
    </div>
  </aside>
</template>
