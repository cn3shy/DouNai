<script setup lang="ts">
import { onMounted, ref } from 'vue';
import ConfirmDialog from '../../../src/components/shared/ConfirmDialog.vue';
import { api } from '../../api';
import { normalizePriceInput } from '../../utils/settings';
import type { ModelPrice, ModelPriceInput } from '../../types';

const prices = ref<ModelPrice[]>([]);
const loading = ref(false);
const msg = ref('');
const busy = ref(false);
const adding = ref(false);
const newRow = ref<ModelPriceInput>({ model: '', inputPerM: 0, outputPerM: 0, cacheReadPerM: 0, currency: 'CNY' });
const confirmTarget = ref<ModelPrice | null>(null);

async function refresh(): Promise<void> {
  loading.value = true;
  try {
    const result = await api.modelPrices();
    prices.value = result.prices;
  } catch {
    msg.value = '单价列表加载失败';
  } finally {
    loading.value = false;
  }
}

function errText(error: unknown, fallback: string): string {
  const body = (error as { body?: { message?: string; error?: string } }).body;
  if (body?.message) return body.message;
  const codes: Record<string, string> = {
    price_exists: '该模型已配置单价',
    invalid_model: '模型名不能为空',
    invalid_currency: '币种只支持 CNY / USD',
    not_found: '该单价配置不存在，请刷新',
  };
  return codes[body?.error ?? ''] ?? fallback;
}

function setNumber(
  row: ModelPrice | ModelPriceInput,
  key: 'inputPerM' | 'outputPerM' | 'cacheReadPerM',
  value: string,
): void {
  (row as unknown as Record<string, unknown>)[key] = normalizePriceInput(value);
}

function onNumber(
  event: Event,
  row: ModelPrice | ModelPriceInput,
  key: 'inputPerM' | 'outputPerM' | 'cacheReadPerM',
): void {
  const input = event.target as HTMLInputElement | null;
  if (input) setNumber(row, key, input.value);
}

async function add(): Promise<void> {
  if (busy.value) return;
  busy.value = true;
  msg.value = '';
  try {
    await api.createModelPrice({ ...newRow.value, model: newRow.value.model.trim() });
    newRow.value = { model: '', inputPerM: 0, outputPerM: 0, cacheReadPerM: 0, currency: 'CNY' };
    adding.value = false;
    await refresh();
  } catch (error) {
    msg.value = errText(error, '新增失败');
  } finally {
    busy.value = false;
  }
}

async function saveRow(price: ModelPrice): Promise<void> {
  if (busy.value) return;
  busy.value = true;
  msg.value = '';
  try {
    await api.updateModelPrice(price.id, {
      model: price.model,
      inputPerM: price.inputPerM,
      outputPerM: price.outputPerM,
      cacheReadPerM: price.cacheReadPerM,
      currency: price.currency,
    });
    await refresh();
    msg.value = '已保存';
  } catch (error) {
    msg.value = errText(error, '保存失败');
    await refresh();
  } finally {
    busy.value = false;
  }
}

function askDelete(price: ModelPrice): void {
  confirmTarget.value = price;
}

async function doDelete(): Promise<void> {
  const price = confirmTarget.value;
  confirmTarget.value = null;
  if (price === null) return;
  busy.value = true;
  msg.value = '';
  try {
    await api.deleteModelPrice(price.id);
    await refresh();
  } catch (error) {
    msg.value = errText(error, '删除失败');
  } finally {
    busy.value = false;
  }
}

onMounted(() => void refresh());
</script>

<template>
  <section id="dn-section-prices" class="dn-settings-section dn-panel">
    <h2>模型单价</h2>
    <p class="dn-settings-desc">按每百万 token 计；配了价的模型才会计入用量页的资金消耗。</p>

    <p v-if="loading" class="dn-settings-note">加载中…</p>

    <div class="dn-table-scroll">
    <table class="dn-usage-table dn-price-table">
      <thead>
        <tr><th>模型</th><th>输入 / M</th><th>输出 / M</th><th>缓存读 / M</th><th>币种</th><th>操作</th></tr>
      </thead>
      <tbody>
        <tr v-for="price in prices" :key="price.id">
          <td><input v-model="price.model" class="dn-cell-input" aria-label="模型名" /></td>
          <td><input :value="price.inputPerM" class="dn-cell-input" type="number" min="0" step="0.001" @input="onNumber($event, price, 'inputPerM')" /></td>
          <td><input :value="price.outputPerM" class="dn-cell-input" type="number" min="0" step="0.001" @input="onNumber($event, price, 'outputPerM')" /></td>
          <td><input :value="price.cacheReadPerM" class="dn-cell-input" type="number" min="0" step="0.001" @input="onNumber($event, price, 'cacheReadPerM')" /></td>
          <td>
            <select v-model="price.currency" class="dn-cell-input" aria-label="币种">
              <option value="CNY">CNY</option>
              <option value="USD">USD</option>
            </select>
          </td>
          <td>
            <div class="dn-price-actions">
              <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="saveRow(price)">保存</button>
              <button class="dn-btn dn-btn--danger dn-btn--sm" type="button" @click="askDelete(price)">删除</button>
            </div>
          </td>
        </tr>

        <tr v-if="adding">
          <td><input v-model="newRow.model" class="dn-cell-input" placeholder="模型名" aria-label="新模型名" /></td>
          <td><input :value="newRow.inputPerM" class="dn-cell-input" type="number" min="0" step="0.001" @input="onNumber($event, newRow, 'inputPerM')" /></td>
          <td><input :value="newRow.outputPerM" class="dn-cell-input" type="number" min="0" step="0.001" @input="onNumber($event, newRow, 'outputPerM')" /></td>
          <td><input :value="newRow.cacheReadPerM" class="dn-cell-input" type="number" min="0" step="0.001" @input="onNumber($event, newRow, 'cacheReadPerM')" /></td>
          <td>
            <select v-model="newRow.currency" class="dn-cell-input" aria-label="新币种">
              <option value="CNY">CNY</option>
              <option value="USD">USD</option>
            </select>
          </td>
          <td>
            <div class="dn-price-actions">
              <button class="dn-btn dn-btn--primary dn-btn--sm" type="button" :disabled="busy" @click="add">添加</button>
              <button class="dn-btn dn-btn--ghost dn-btn--sm" type="button" @click="adding = false">取消</button>
            </div>
          </td>
        </tr>

        <tr v-if="prices.length === 0 && !adding">
          <td colspan="6" class="dn-muted">还没有单价配置</td>
        </tr>
      </tbody>
    </table>
    </div>

    <div class="dn-settings-actions">
      <button class="dn-btn dn-btn--sm" type="button" @click="adding = true">新增单价</button>
    </div>

    <p v-if="msg !== ''" class="dn-settings-msg">{{ msg }}</p>

    <ConfirmDialog
      :open="confirmTarget !== null"
      :title="`删除模型「${confirmTarget?.model ?? ''}」的单价？`"
      body="删除后该模型的请求不再计花费。"
      confirm-label="删除"
      :danger="true"
      @confirm="doDelete"
      @cancel="confirmTarget = null"
    />
  </section>
</template>
