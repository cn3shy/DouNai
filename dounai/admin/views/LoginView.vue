<script setup lang="ts">
import { onMounted } from 'vue';
import BrandMark from '../../src/components/shared/BrandMark.vue';

onMounted(() => {
  // 后台无密码登录：直接进 ShyID 授权流程，成功后由 app_roles=Admin 放行。
  window.location.href = '/api/auth/login?redirect=/admin';
});
</script>

<template>
  <div class="dn-login">
    <form class="dn-login-card" @submit.prevent>
      <div class="dn-login-head">
        <BrandMark :size="44" />
        <div>
          <div class="dn-login-brand">豆奶</div>
          <div class="dn-login-sub">后场 · Dounai 操作台</div>
        </div>
      </div>

      <p class="dn-login-title">正在跳转 ShyID 登录…</p>
      <p class="dn-login-hint">需要 app_roles 含 Admin 的 ShyID 账号；普通用户仅可使用前台聊天。</p>

      <div class="dn-login-form">
        <button class="dn-btn dn-btn--primary dn-btn--block" type="submit">如果未跳转，点这里登录</button>
        <a class="dn-login-alt" href="/api/auth/login?redirect=/admin">手动进入登录</a>
      </div>
    </form>
  </div>
</template>

<style scoped>
.dn-login-hint {
  margin: 6px 0 0;
  font-size: 12px;
  opacity: 0.7;
}
.dn-login-alt {
  display: block;
  margin-top: 10px;
  text-align: center;
  font-size: 12px;
  opacity: 0.7;
}
</style>
