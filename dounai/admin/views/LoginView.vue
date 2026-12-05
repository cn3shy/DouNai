<script setup lang="ts">
import { onMounted, ref } from 'vue';
import BrandMark from '../../src/components/shared/BrandMark.vue';
import { login, state } from '../store';

const password = ref('');
const submitting = ref(false);
const input = ref<HTMLInputElement | null>(null);

async function submit(): Promise<void> {
  if (password.value === '' || submitting.value) return;
  submitting.value = true;
  await login(password.value);
  submitting.value = false;
  if (!state.authed) password.value = '';
}

onMounted(() => input.value?.focus());
</script>

<template>
  <div class="dn-login">
    <form class="dn-login-card" @submit.prevent="submit">
      <div class="dn-login-head">
        <BrandMark :size="44" />
        <div>
          <div class="dn-login-brand">豆奶</div>
          <div class="dn-login-sub">后场 · Dounai 操作台</div>
        </div>
      </div>

      <p class="dn-login-title">输入管理员密码</p>

      <div class="dn-login-form">
        <input
          ref="input"
          v-model="password"
          type="password"
          placeholder="管理员密码"
          autocomplete="current-password"
          aria-label="管理员密码"
        />
        <p v-if="state.loginError" class="dn-login-error" role="alert">{{ state.loginError }}</p>
        <button class="dn-btn dn-btn--primary dn-btn--block" type="submit" :disabled="submitting || password === ''">
          {{ submitting ? '进入中…' : '进入' }}
        </button>
      </div>
    </form>
  </div>
</template>
