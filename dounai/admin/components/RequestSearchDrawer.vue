<script setup lang="ts">
import RequestMonitor from './RequestMonitor.vue';

defineEmits<{ close: []; 'open-thread': [id: string] }>();
</script>

<template>
  <div class="drawer-backdrop" @click="$emit('close')"></div>
  <aside class="drawer-panel">
    <header class="drawer-head">
      <h2>请求检索</h2>
      <button class="ghost-btn small" @click="$emit('close')">关闭</button>
    </header>
    <div class="drawer-scroll">
      <RequestMonitor @open-thread="$emit('open-thread', $event)" />
    </div>
  </aside>
</template>
