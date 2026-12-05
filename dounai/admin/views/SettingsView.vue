<script setup lang="ts">
import { onMounted } from 'vue';
import CallerKeySection from '../components/settings/CallerKeySection.vue';
import PricesSection from '../components/settings/PricesSection.vue';
import ProvidersSection from '../components/settings/ProvidersSection.vue';
import SettingsSections from '../components/settings/SettingsSections.vue';
import { setStatusText } from '../store';

const sections = [
  { id: 'dn-section-key', label: '调用方 Key' },
  { id: 'dn-section-providers', label: 'AI 厂商' },
  { id: 'dn-section-prices', label: '模型单价' },
  { id: 'dn-section-defaults', label: '服务默认值' },
  { id: 'dn-section-sensitive', label: '敏感词' },
  { id: 'dn-section-memory', label: '长期记忆' },
  { id: 'dn-section-password', label: '管理员密码' },
];

function scrollTo(id: string): void {
  const target = document.getElementById(id);
  if (target === null) return;
  const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  target.scrollIntoView({ behavior: reduced ? 'auto' : 'smooth', block: 'start' });
}

onMounted(() => setStatusText('服务设置'));
</script>

<template>
  <div class="dn-settings">
    <nav class="dn-settings-nav" aria-label="设置分节">
      <button v-for="section in sections" :key="section.id" type="button" @click="scrollTo(section.id)">
        {{ section.label }}
      </button>
    </nav>

    <div class="dn-settings-body">
      <CallerKeySection />
      <ProvidersSection />
      <PricesSection />
      <SettingsSections />
    </div>
  </div>
</template>
