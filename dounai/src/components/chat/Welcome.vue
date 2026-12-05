<script setup lang="ts">
import BrandMark from '../shared/BrandMark.vue';

defineEmits<{ fill: [text: string] }>();

const items = [
  {
    title: '写周报',
    hint: '把完成、卡点、下周计划理成一份',
    fill: '帮我写一份本周工作周报，内容包括完成事项、遇到的问题和下周计划',
  },
  {
    title: '解释代码',
    hint: '贴一段看不懂的代码，我逐行讲',
    fill: '解释一下这段代码的作用：',
  },
  {
    title: '周末计划',
    hint: '两天短途，轻松、预算 1000 内',
    fill: '帮我规划一个周末两天的短途旅行，轻松一点，预算 1000 元以内',
  },
  {
    title: '写首小诗',
    hint: '以「秋天的傍晚」为题',
    fill: '以「秋天的傍晚」为题写一首小诗',
  },
];
</script>

<template>
  <section class="dn-welcome">
    <div class="dn-welcome-mark">
      <BrandMark :size="56" />
    </div>
    <h1 class="dn-welcome-brand">豆奶</h1>
    <p class="dn-welcome-question">今天想聊点什么？</p>

    <div class="dn-welcome-menu">
      <button
        v-for="item in items"
        :key="item.title"
        class="dn-welcome-item"
        type="button"
        @click="$emit('fill', item.fill)"
      >
        <span class="dn-welcome-item-title">{{ item.title }}</span>
        <span class="dn-welcome-item-hint">{{ item.hint }}</span>
      </button>
    </div>

    <p class="dn-welcome-hint">Enter 发送 · Shift + Enter 换行</p>
  </section>
</template>
