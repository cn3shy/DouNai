<script setup lang="ts">
import { computed, ref } from 'vue';
import { state, updateSettings } from '../../store';

const defaultProviderId = ref(state.settings?.defaultProviderId ?? '');
const rateLimit = ref(String(state.settings?.pageRateLimit ?? 10));
const providerProtocol = ref<'anthropic' | 'openai'>(state.settings?.providerProtocol ?? 'anthropic');
const maxTokens = ref(String(state.settings?.providerMaxTokens ?? 8192));

const sensitiveWords = ref(state.settings?.sensitiveWords ?? '');
const sensitiveEnabled = ref(state.settings?.sensitiveFilterEnabled ?? true);
const memoryEnabled = ref(state.settings?.memoryEnabled ?? true);

const currentPassword = ref('');
const newPassword = ref('');
const busy = ref(false);

const basicMsg = ref('');
const sensitiveMsg = ref('');
const memoryMsg = ref('');
const passwordMsg = ref('');

const providerOptions = computed(() => state.providers);

async function saveBasic(): Promise<void> {
  busy.value = true;
  basicMsg.value = '';
  const result = await updateSettings({
    defaultProviderId: defaultProviderId.value,
    pageRateLimit: Math.round(Number(rateLimit.value)),
    providerProtocol: providerProtocol.value,
    providerMaxTokens: Math.round(Number(maxTokens.value)),
  });
  basicMsg.value = result.ok ? '已保存' : (result.error ?? '保存失败');
  busy.value = false;
}

async function saveSensitive(): Promise<void> {
  busy.value = true;
  sensitiveMsg.value = '';
  const result = await updateSettings({
    sensitiveWords: sensitiveWords.value,
    sensitiveFilterEnabled: sensitiveEnabled.value,
  });
  sensitiveMsg.value = result.ok ? '已保存' : (result.error ?? '保存失败');
  busy.value = false;
}

async function saveMemory(): Promise<void> {
  busy.value = true;
  memoryMsg.value = '';
  const result = await updateSettings({ memoryEnabled: memoryEnabled.value });
  memoryMsg.value = result.ok ? '已保存' : (result.error ?? '保存失败');
  busy.value = false;
}

async function savePassword(): Promise<void> {
  busy.value = true;
  passwordMsg.value = '';
  const result = await updateSettings({
    adminPassword: newPassword.value,
    currentPassword: currentPassword.value,
  });
  passwordMsg.value = result.ok ? '密码已更新' : (result.error ?? '保存失败');
  if (result.ok) {
    currentPassword.value = '';
    newPassword.value = '';
  }
  busy.value = false;
}
</script>

<template>
  <section id="dn-section-defaults" class="dn-settings-section dn-panel">
    <h2>服务默认值</h2>
    <p class="dn-settings-desc">别名匹配不到厂商、或豆奶页选的模型已失效时，静默回落到默认厂商。</p>

    <div class="dn-form-grid">
      <label class="dn-field">
        <span>默认厂商</span>
        <select v-model="defaultProviderId">
          <option value="">（未设置）</option>
          <option v-for="provider in providerOptions" :key="provider.id" :value="provider.id">
            {{ provider.name }}（{{ provider.model }}）
          </option>
        </select>
      </label>
      <label class="dn-field">
        <span>豆奶页频率限制（次/分钟/IP，0 = 不限）</span>
        <input v-model="rateLimit" inputmode="numeric" />
      </label>
      <label class="dn-field">
        <span>上游协议</span>
        <select v-model="providerProtocol">
          <option value="anthropic">Anthropic Messages</option>
          <option value="openai">OpenAI 兼容</option>
        </select>
      </label>
      <label class="dn-field">
        <span>输出上限 max_tokens（1–32768，默认 8192）</span>
        <input v-model="maxTokens" inputmode="numeric" />
      </label>
    </div>

    <div class="dn-settings-actions">
      <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" :disabled="busy" @click="saveBasic">保存</button>
    </div>
    <p v-if="basicMsg !== ''" class="dn-settings-msg">{{ basicMsg }}</p>
    <p v-if="providerProtocol === 'anthropic'" class="dn-settings-note">
      当前使用 Anthropic Messages 协议：请确认各厂商的 Base URL 与模型名均支持该协议，否则上游请求会失败。
    </p>
  </section>

  <section id="dn-section-sensitive" class="dn-settings-section dn-panel">
    <h2>敏感词屏蔽</h2>
    <p class="dn-settings-desc">只作用于豆奶公开入口；命中后不请求上游、不建会话、不消耗 token。</p>

    <label class="dn-check">
      <input v-model="sensitiveEnabled" type="checkbox" />
      拦截豆奶公开入口的垃圾话（命中后不回复）
    </label>

    <label class="dn-field dn-sensitive-field">
      <span>敏感词（每行一个，留空使用内置词库；# 开头为注释）</span>
      <textarea v-model="sensitiveWords" rows="6" placeholder="每行一个词"></textarea>
    </label>

    <div class="dn-settings-actions">
      <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" :disabled="busy" @click="saveSensitive">保存</button>
    </div>
    <p v-if="sensitiveMsg !== ''" class="dn-settings-msg">{{ sensitiveMsg }}</p>
  </section>

  <section id="dn-section-memory" class="dn-settings-section dn-panel">
    <h2>长期记忆</h2>
    <p class="dn-settings-desc">每轮回复后异步提取用户画像，跨会话注入 system prompt（按匿名设备隔离）。</p>

    <label class="dn-check">
      <input v-model="memoryEnabled" type="checkbox" />
      开启长期记忆
    </label>

    <div class="dn-settings-actions">
      <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" :disabled="busy" @click="saveMemory">保存</button>
    </div>
    <p v-if="memoryMsg !== ''" class="dn-settings-msg">{{ memoryMsg }}</p>
    <p class="dn-settings-note">开启后每轮对话会多一次小模型调用（输出上限 400 token）用于更新画像；关闭后不再注入也不再更新。</p>
  </section>

  <section id="dn-section-password" class="dn-settings-section dn-panel">
    <h2>修改管理员密码</h2>
    <div class="dn-form-grid">
      <label class="dn-field">
        <span>当前密码</span>
        <input v-model="currentPassword" type="password" autocomplete="current-password" />
      </label>
      <label class="dn-field">
        <span>新密码</span>
        <input v-model="newPassword" type="password" autocomplete="new-password" />
      </label>
    </div>

    <div class="dn-settings-actions">
      <button
        class="dn-btn dn-btn--primary dn-btn--sm"
        type="button"
        :disabled="busy || newPassword === ''"
        @click="savePassword"
      >
        更新密码
      </button>
    </div>
    <p v-if="passwordMsg !== ''" class="dn-settings-msg">{{ passwordMsg }}</p>
  </section>
</template>
