<script setup lang="ts">
withDefaults(defineProps<{ message: string; kind?: 'info' | 'danger' }>(), {
  kind: 'info',
});
</script>

<template>
  <Transition name="dn-toast-fade">
    <div
      v-if="message !== ''"
      class="dn-toast"
      :class="{ 'dn-toast--danger': kind === 'danger' }"
      :role="kind === 'danger' ? 'alert' : 'status'"
    >
      {{ message }}
    </div>
  </Transition>
</template>
