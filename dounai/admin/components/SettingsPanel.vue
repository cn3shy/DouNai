<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { api } from '../api';
import { regenerateKey, state, updateSettings } from '../store';
import type { ModelPrice } from '../types';
import ModelPriceTable from './ModelPriceTable.vue';
import ProviderSettings from './ProviderSettings.vue';

const currentPassword = ref('');
const newPassword = ref('');
const basicMsg = ref('');
const pwdMsg = ref('');
const sensitiveWords = ref(state.settings?.sensitiveWords ?? '');
const sensitiveEnabled = ref(state.settings?.sensitiveFilterEnabled ?? true);
const sensitiveMsg = ref('');
const memoryEnabled = ref(state.settings?.memoryEnabled ?? true);
const memoryMsg = ref('');
const keyMsg = ref('');
const keyCopied = ref(false);
const configMsg = ref('');
const configCopied = ref(false);
const busy = ref(false);

const defaultProviderId = ref(state.settings?.defaultProviderId ?? '');
const rateLimit = ref(String(state.settings?.pageRateLimit ?? 10));
const providerProtocol = ref<'anthropic' | 'openai'>(state.settings?.providerProtocol ?? 'anthropic');
const maxTokens = ref(String(state.settings?.providerMaxTokens ?? 8192));

const providerOptions = computed(() => state.providers);

async function copyKey(): Promise<void> {
  const key = state.settings?.callerKey ?? '';
  if (key === '') return;
  try {
    await navigator.clipboard.writeText(key);
  } catch {
    // 非 HTTPS 上下文里 clipboard API 不可用，提示手动复制
    keyMsg.value = '复制失败，请手动选中上面的 Key 复制';
    return;
  }
  keyMsg.value = '';
  keyCopied.value = true;
  setTimeout(() => (keyCopied.value = false), 1500);
}

/**
 * 复制给调用方的接入配置：Base URL / API Key / 模型名三行。
 * 模型名取默认厂商的公开别名（没设则留空由调用方自填）。
 */
function configText(): string {
  const key = state.settings?.callerKey ?? '';
  const provider = state.providers.find((p) => p.id === state.settings?.defaultProviderId);
  const model = provider?.name ?? 'dounai';
  return `Base URL: ${window.location.origin}/v1\nAPI Key: ${key}\nModel: ${model}`;
}

async function copyConfig(): Promise<void> {
  if ((state.settings?.callerKey ?? '') === '') return;
  try {
    await navigator.clipboard.writeText(configText());
  } catch {
    configMsg.value = '复制失败，请手动选中上面的 Key 复制';
    return;
  }
  configMsg.value = '';
  configCopied.value = true;
  setTimeout(() => (configCopied.value = false), 1500);
}

async function resetKey(): Promise<void> {
  if (!confirm('重新生成后旧 Key 立即失效，所有调用方都要改配置。确定继续？')) return;
  busy.value = true;
  try {
    await regenerateKey();
    keyMsg.value = '已重新生成 ✓ 记得通知所有调用方更新配置';
  } catch {
    keyMsg.value = '重新生成失败';
  }
  busy.value = false;
}

async function saveBasic(): Promise<void> {
  busy.value = true;
  basicMsg.value = '';
  const res = await updateSettings({
    defaultProviderId: defaultProviderId.value,
    pageRateLimit: Math.round(Number(rateLimit.value)),
    providerProtocol: providerProtocol.value,
    providerMaxTokens: Math.round(Number(maxTokens.value)),
  });
  basicMsg.value = res.ok ? '已保存 ✓' : (res.error ?? '保存失败');
  busy.value = false;
}

async function saveSensitive(): Promise<void> {
  busy.value = true;
  sensitiveMsg.value = '';
  const res = await updateSettings({
    sensitiveWords: sensitiveWords.value,
    sensitiveFilterEnabled: sensitiveEnabled.value,
  });
  sensitiveMsg.value = res.ok ? '已保存 ✓' : (res.error ?? '保存失败');
  busy.value = false;
}

async function saveMemory(): Promise<void> {
  busy.value = true;
  memoryMsg.value = '';
  const res = await updateSettings({ memoryEnabled: memoryEnabled.value });
  memoryMsg.value = res.ok ? '已保存 ✓' : (res.error ?? '保存失败');
  busy.value = false;
}

async function savePassword(): Promise<void> {
  busy.value = true;
  pwdMsg.value = '';
  const res = await updateSettings({
    adminPassword: newPassword.value,
    currentPassword: currentPassword.value,
  });
  pwdMsg.value = res.ok ? '密码已更新 ✓' : (res.error ?? '保存失败');
  if (res.ok) {
    currentPassword.value = '';
    newPassword.value = '';
  }
  busy.value = false;
}

const prices = ref<ModelPrice[]>([]);

async function refreshPrices(): Promise<void> {
  try {
    const res = await api.modelPrices();
    prices.value = res.prices;
  } catch {
    /* 单价加载失败不阻塞设置页 */
  }
}

onMounted(() => void refreshPrices());
</script>

<template>
  <div class="settings-page">
    <header class="page-head">
      <div class="page-title">
        <h2>设置</h2>
        <span class="muted">Key · 厂商 · 单价 · 服务默认值</span>
      </div>
    </header>

    <section class="settings-body">
        <h3>调用方 Key</h3>
        <div class="key-row">
          <code class="key-value">{{ state.settings?.callerKey || '（尚未生成）' }}</code>
          <button class="ghost-btn small" :disabled="!state.settings?.callerKey" @click="copyKey">
            {{ keyCopied ? '已复制 ✓' : '复制' }}
          </button>
          <button class="ghost-btn small danger" :disabled="busy" @click="resetKey">重新生成</button>
        </div>
        <p class="note muted">
          全项目只有这一个 Key，所有调用方共用。重新生成后旧 Key <b>立即失效</b>。
        </p>
        <div class="share-row">
          <button class="ghost-btn small" :disabled="!state.settings?.callerKey" @click="copyConfig">
            {{ configCopied ? '已复制 ✓' : '复制接入配置' }}
          </button>
          <span class="note muted">Base URL + API Key + 模型名三行，直接发给调用方</span>
        </div>
        <p v-if="configMsg" class="note">{{ configMsg }}</p>
        <p v-if="keyMsg" class="note">{{ keyMsg }}</p>

        <h3>AI 厂商</h3>
        <ProviderSettings />

        <h3>模型单价</h3>
        <ModelPriceTable />

        <h3>服务默认值</h3>
        <div class="key-form">
          <label>
            默认厂商
            <select v-model="defaultProviderId">
              <option value="">（未设置）</option>
              <option v-for="p in providerOptions" :key="p.id" :value="p.id">
                {{ p.name }}（{{ p.model }}）
              </option>
            </select>
          </label>
          <label>
            豆奶页频率限制（次/分钟/IP，0 = 不限）
            <input v-model="rateLimit" inputmode="numeric" />
          </label>
          <label>
            上游协议
            <select v-model="providerProtocol">
              <option value="anthropic">Anthropic Messages</option>
              <option value="openai">OpenAI 兼容</option>
            </select>
          </label>
          <label>
            输出上限 max_tokens（1–32768，默认 8192）
            <input v-model="maxTokens" inputmode="numeric" />
          </label>
          <button class="primary-btn" :disabled="busy" @click="saveBasic">保存</button>
        </div>
        <p v-if="basicMsg" class="note">{{ basicMsg }}</p>
        <p v-if="providerProtocol === 'anthropic'" class="note muted">
          当前使用 Anthropic Messages 协议：请确认各厂商的 Base URL 与模型名均支持该协议，否则上游请求会失败。
        </p>
        <p class="note muted">
          请求里的模型别名匹配不到厂商、或豆奶页选的模型已失效时，静默回落到默认厂商。
          没有配置任何厂商时，豆奶页与 /v1 都会返回明确错误。
        </p>

        <h3>敏感词屏蔽</h3>
        <label class="check-row">
          <input v-model="sensitiveEnabled" type="checkbox" />
          拦截豆奶公开入口的垃圾话（命中后不回复）
        </label>
        <div class="key-form">
          <label class="sensitive-field">
            敏感词（每行一个，留空使用内置词库）
            <textarea v-model="sensitiveWords" rows="6" placeholder="每行一个词，# 开头为注释"></textarea>
          </label>
          <button class="primary-btn" :disabled="busy" @click="saveSensitive">保存</button>
        </div>
        <p v-if="sensitiveMsg" class="note">{{ sensitiveMsg }}</p>
        <p class="note muted">
          只作用于豆奶 <code>/api/chat</code>；通过 dounai Key 接入的 OpenAI / Anthropic 协议不受影响。
          命中后不请求上游、不创建会话、不消耗 token。
        </p>

        <h3>长期记忆</h3>
        <label class="check-row">
          <input v-model="memoryEnabled" type="checkbox" />
          每轮回复后异步提取用户画像，跨会话记住（按匿名设备隔离）
        </label>
        <div class="key-form">
          <button class="primary-btn" :disabled="busy" @click="saveMemory">保存</button>
        </div>
        <p v-if="memoryMsg" class="note">{{ memoryMsg }}</p>
        <p class="note muted">
          开启后每轮对话会多一次小模型调用（输出上限 400 token）用于更新记忆画像；
          画像随 system prompt 注入豆奶页的对话。关闭后不再注入也不再更新，已有画像保留在数据库里。
        </p>

        <h3>修改管理员密码</h3>
        <div class="key-form">
          <label>当前密码 <input v-model="currentPassword" type="password" autocomplete="current-password" /></label>
          <label>新密码 <input v-model="newPassword" type="password" autocomplete="new-password" /></label>
          <button class="primary-btn" :disabled="busy || newPassword === ''" @click="savePassword">更新</button>
        </div>
        <p v-if="pwdMsg" class="note">{{ pwdMsg }}</p>
      </section>
  </div>
</template>
