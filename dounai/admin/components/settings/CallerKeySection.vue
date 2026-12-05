<script setup lang="ts">
import { computed, ref } from 'vue';
import ConfirmDialog from '../../../src/components/shared/ConfirmDialog.vue';
import { copyText } from '../../../src/clipboard';
import { regenerateKey, state } from '../../store';
import { callerConfigText } from '../../utils/settings';

const keyCopied = ref(false);
const configCopied = ref(false);
const msg = ref('');
const busy = ref(false);
const confirmOpen = ref(false);

const key = computed(() => state.settings?.callerKey ?? '');
const defaultModel = computed(() => {
  const provider = state.providers.find((item) => item.id === state.settings?.defaultProviderId);
  return provider?.name ?? 'dounai';
});

async function copyKey(): Promise<void> {
  if (key.value === '') return;
  const ok = await copyText(key.value);
  if (!ok) {
    msg.value = '复制失败，请手动选中上面的 Key 复制';
    return;
  }
  msg.value = '';
  keyCopied.value = true;
  setTimeout(() => { keyCopied.value = false; }, 1500);
}

async function copyConfig(): Promise<void> {
  if (key.value === '') return;
  const ok = await copyText(callerConfigText(window.location.origin, key.value, defaultModel.value));
  if (!ok) {
    msg.value = '复制失败，请手动选中上面的 Key 复制';
    return;
  }
  msg.value = '';
  configCopied.value = true;
  setTimeout(() => { configCopied.value = false; }, 1500);
}

async function resetKey(): Promise<void> {
  confirmOpen.value = false;
  busy.value = true;
  msg.value = '';
  try {
    await regenerateKey();
    msg.value = '已重新生成，记得通知所有调用方更新配置';
  } catch {
    msg.value = '重新生成失败';
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <section id="dn-section-key" class="dn-settings-section dn-panel">
    <h2>调用方 Key</h2>
    <p class="dn-settings-desc">全项目只有一个 Key，所有调用方共用；重新生成后旧 Key 立即失效。</p>

    <code class="dn-code dn-key-value">{{ key || '（尚未生成）' }}</code>

    <div class="dn-settings-actions">
      <button class="dn-btn dn-btn--sm" type="button" :disabled="key === ''" @click="copyKey">
        {{ keyCopied ? '已复制' : '复制 Key' }}
      </button>
      <button class="dn-btn dn-btn--danger dn-btn--sm" type="button" :disabled="busy || key === ''" @click="confirmOpen = true">
        重新生成
      </button>
      <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" :disabled="key === ''" @click="copyConfig">
        {{ configCopied ? '已复制' : '复制接入配置' }}
      </button>
    </div>

    <p class="dn-settings-note">接入配置是 Base URL、API Key、模型名三行，可以直接发给调用方。</p>
    <p v-if="msg !== ''" class="dn-settings-msg">{{ msg }}</p>

    <ConfirmDialog
      :open="confirmOpen"
      title="重新生成调用方 Key？"
      body="旧 Key 立即失效，所有调用方都要改配置。"
      confirm-label="重新生成"
      :danger="true"
      @confirm="resetKey"
      @cancel="confirmOpen = false"
    />
  </section>
</template>
