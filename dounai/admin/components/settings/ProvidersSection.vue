<script setup lang="ts">
import { computed, nextTick, ref } from 'vue';
import ConfirmDialog from '../../../src/components/shared/ConfirmDialog.vue';
import { removeProvider, saveProvider, state, testProvider } from '../../store';
import type { ProviderInfo } from '../../types';

const editingId = ref<string | null>(null);
const form = ref({ name: '', displayName: '', baseUrl: '', apiKey: '', model: '', pageVisible: true });
const busy = ref(false);
const msg = ref('');
const testResults = ref<Record<string, { ok: boolean; text: string }>>({});
const confirmTarget = ref<ProviderInfo | null>(null);
const formEl = ref<HTMLElement | null>(null);

const isEditing = computed(() => editingId.value !== null);

function resultOf(id: string): { ok: boolean; text: string } | null {
  return testResults.value[id] ?? null;
}

function resetForm(): void {
  editingId.value = null;
  form.value = { name: '', displayName: '', baseUrl: '', apiKey: '', model: '', pageVisible: true };
}

function startEdit(provider: ProviderInfo): void {
  editingId.value = provider.id;
  form.value = {
    name: provider.name,
    displayName: provider.displayName ?? '',
    baseUrl: provider.baseUrl,
    apiKey: '',
    model: provider.model,
    pageVisible: provider.pageVisible,
  };
  msg.value = '';
  void nextTick(() => formEl.value?.scrollIntoView({ behavior: 'smooth', block: 'nearest' }));
}

async function save(): Promise<void> {
  busy.value = true;
  msg.value = '';
  const result = await saveProvider(
    {
      name: form.value.name.trim(),
      displayName: form.value.displayName.trim(),
      baseUrl: form.value.baseUrl.trim(),
      apiKey: form.value.apiKey,
      model: form.value.model.trim(),
      pageVisible: form.value.pageVisible,
    },
    editingId.value ?? undefined,
  );
  busy.value = false;
  if (result.ok) {
    msg.value = '已保存';
    resetForm();
  } else {
    msg.value = result.error ?? '保存失败';
  }
}

function askRemove(provider: ProviderInfo): void {
  confirmTarget.value = provider;
}

async function doRemove(): Promise<void> {
  const provider = confirmTarget.value;
  confirmTarget.value = null;
  if (provider === null) return;
  const result = await removeProvider(provider.id);
  if (!result.ok) {
    msg.value = result.error ?? '删除失败';
    return;
  }
  if (editingId.value === provider.id) resetForm();
}

async function test(provider: ProviderInfo): Promise<void> {
  testResults.value[provider.id] = { ok: true, text: '测试中…' };
  const result = await testProvider(provider.id);
  testResults.value[provider.id] = result.ok
    ? { ok: true, text: `可用 · ${result.latencyMs} ms · ${(result.preview ?? '').slice(0, 40)}` }
    : { ok: false, text: result.error ?? '测试失败' };
}
</script>

<template>
  <section id="dn-section-providers" class="dn-settings-section dn-panel">
    <h2>AI 厂商</h2>
    <p class="dn-settings-desc">对外只暴露公开别名；真实上游模型名、接口地址与 Key 不出服务端。</p>

    <p v-if="state.providers.length === 0" class="dn-settings-note">还没有厂商配置，填好下面的表单即可添加。</p>

    <div v-else class="dn-provider-list">
      <div v-for="provider in state.providers" :key="provider.id" class="dn-provider-row">
        <div class="dn-provider-main">
          <div class="dn-provider-title">
            <b>{{ provider.displayName || provider.name }}</b>
            <span v-if="provider.displayName" class="dn-tag" title="公开别名">{{ provider.name }}</span>
            <span class="dn-tag">{{ provider.model }}</span>
            <span v-if="provider.pageVisible" class="dn-tag">豆奶页可见</span>
          </div>
          <div class="dn-provider-url">{{ provider.baseUrl }}</div>
          <div class="dn-provider-key">Key：{{ provider.apiKeyMasked || '未设置' }}</div>
          <div
            v-if="resultOf(provider.id) !== null"
            class="dn-provider-test"
            :class="resultOf(provider.id)?.ok ? 'ok' : 'danger'"
          >
            {{ resultOf(provider.id)?.text }}
          </div>
        </div>
        <div class="dn-provider-actions">
          <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="test(provider)">测试</button>
          <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="startEdit(provider)">编辑</button>
          <button class="dn-btn dn-btn--danger dn-btn--sm" type="button" @click="askRemove(provider)">删除</button>
        </div>
      </div>
    </div>

    <div ref="formEl" class="dn-provider-form">
      <h3>{{ isEditing ? '编辑厂商' : '添加厂商' }}</h3>
      <div class="dn-form-grid">
        <label class="dn-field">
          <span>公开别名（路由与 /v1 的 model id）</span>
          <input v-model="form.name" placeholder="豆奶-Pro" />
        </label>
        <label class="dn-field">
          <span>前端显示名（访客可见；留空显示公开别名）</span>
          <input v-model="form.displayName" placeholder="豆奶 Pro" />
        </label>
        <label class="dn-field">
          <span>上游模型名</span>
          <input v-model="form.model" placeholder="deepseek-chat" />
        </label>
        <label class="dn-field wide">
          <span>接口地址（Base URL，不含 /v1/messages 或 /chat/completions）</span>
          <input v-model="form.baseUrl" placeholder="https://api.deepseek.com/anthropic" />
        </label>
        <label class="dn-field wide">
          <span>API Key</span>
          <input
            v-model="form.apiKey"
            type="password"
            autocomplete="off"
            :placeholder="isEditing ? '留空表示不修改' : 'sk-...'"
          />
        </label>
        <label class="dn-check wide">
          <input v-model="form.pageVisible" type="checkbox" />
          对豆奶页开放（访客能在模型选择器里看到并选用）
        </label>
      </div>

      <div class="dn-settings-actions">
        <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" :disabled="busy" @click="save">
          {{ isEditing ? '保存修改' : '添加厂商' }}
        </button>
        <button v-if="isEditing" class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="resetForm">取消</button>
      </div>

      <p v-if="msg !== ''" class="dn-settings-msg">{{ msg }}</p>
      <p class="dn-settings-note">
        上游协议在「服务默认值」统一选择。Anthropic Messages 用厂商的 /anthropic 地址；
        OpenAI 兼容用厂商的 /v1 地址。API Key 只存数据库，编辑时留空即沿用旧 Key。
      </p>
    </div>

    <ConfirmDialog
      :open="confirmTarget !== null"
      :title="`删除厂商「${confirmTarget?.name ?? ''}」？`"
      body="历史回复不受影响；删除后将无法再通过这个别名路由。"
      confirm-label="删除"
      :danger="true"
      @confirm="doRemove"
      @cancel="confirmTarget = null"
    />
  </section>
</template>
