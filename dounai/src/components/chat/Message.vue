<script setup lang="ts">
import { computed, ref } from 'vue';
import BrandMark from '../shared/BrandMark.vue';
import AppIcon from '../shared/AppIcon.vue';
import { copyText } from '../../clipboard';
import { renderMarkdown } from '../../markdown';
import type { CurrentUser } from '../../api';
import type { ChatMessage } from '../../types';

const props = defineProps<{
  message: ChatMessage;
  isLastAssistant: boolean;
  isStreaming: boolean;
  retryBlocked?: boolean;
  sender: CurrentUser | null;
}>();

const emit = defineEmits<{
  regenerate: [];
  'open-image': [src: string];
}>();

const html = computed(() => renderMarkdown(props.message.content || ''));
const copyLabel = ref('复制');

async function onCopy(): Promise<void> {
  const text = props.message.content
    || (props.message.error ? props.message.errorMsg || '出错了，请重试' : '');
  copyLabel.value = (await copyText(text)) ? '已复制' : '复制失败';
  setTimeout(() => { copyLabel.value = '复制'; }, 1500);
}

async function onBubbleClick(event: MouseEvent): Promise<void> {
  const target = event.target as HTMLElement | null;
  const button = target?.closest('.code-copy') as HTMLButtonElement | null;
  if (!button) return;
  const code = button.closest('pre')?.querySelector('code');
  if (!code) return;
  const ok = await copyText(code.textContent || '');
  button.textContent = ok ? '已复制' : '复制失败';
  button.classList.toggle('done', ok);
  setTimeout(() => {
    button.textContent = '复制';
    button.classList.remove('done');
  }, 1500);
}
</script>

<template>
  <article class="dn-msg" :class="message.role">
    <template v-if="message.role === 'user'">
      <div class="dn-msg-ticket">
        <div class="dn-msg-sign dn-msg-sign--user">
          <img v-if="sender?.avatarUrl" :src="sender.avatarUrl" alt="" referrerpolicy="no-referrer" />
          <span v-else>{{ (sender?.nickname || sender?.username || '你').slice(0, 1) }}</span>
          <span class="dn-msg-user-name">{{ sender?.nickname || sender?.username || '你' }}</span>
        </div>
        <div v-if="message.images?.length" class="dn-msg-images">
          <button
            v-for="(src, index) in message.images"
            :key="index"
            class="dn-msg-image"
            type="button"
            aria-label="查看图片"
            @click="emit('open-image', src)"
          >
            <img :src="src" alt="图片" loading="lazy" />
          </button>
        </div>
        <p v-if="message.content" class="dn-msg-user-text">{{ message.content }}</p>
      </div>
      <div class="dn-msg-actions dn-msg-actions--user">
        <button class="dn-act" type="button" @click="onCopy">{{ copyLabel }}</button>
      </div>
    </template>

    <template v-else>
      <div class="dn-msg-assistant">
        <div class="dn-msg-sign">
          <BrandMark :size="20" />
          <span>豆奶</span>
        </div>

        <div v-if="message.error" class="dn-msg-error">
          <strong>没有生成成功</strong>
          <p>{{ message.errorMsg || '出错了，请重试' }}</p>
          <button class="dn-btn dn-btn--sm" type="button" @click="emit('regenerate')">重试</button>
        </div>

        <template v-else>
          <details v-if="message.reasoning" class="dn-reasoning" :open="!message.content">
            <summary>
              <AppIcon class="dn-reasoning-chev" name="chevron-right" :size="12" />
              思考过程
            </summary>
            <div class="dn-reasoning-body">{{ message.reasoning }}</div>
          </details>

          <div class="dn-md" v-html="html" @click="onBubbleClick"></div>
          <span v-if="isStreaming" class="dn-cursor" aria-hidden="true"></span>
        </template>

        <div class="dn-msg-actions">
          <button class="dn-act" type="button" @click="onCopy">{{ copyLabel }}</button>
          <button
            v-if="isLastAssistant && !message.error && !retryBlocked"
            class="dn-act"
            type="button"
            @click="emit('regenerate')"
          >
            <AppIcon name="refresh" :size="13" />
            重新生成
          </button>
          <button
            v-if="message.error && !retryBlocked"
            class="dn-act"
            type="button"
            @click="emit('regenerate')"
          >
            <AppIcon name="refresh" :size="13" />
            重试
          </button>
        </div>
      </div>
    </template>
  </article>
</template>

<style scoped>
.dn-msg-sign--user {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin-bottom: 7px;
}

.dn-msg-sign--user img,
.dn-msg-sign--user span:first-child {
  width: 20px;
  height: 20px;
  border-radius: 999px;
  object-fit: cover;
  display: grid;
  place-items: center;
  background: var(--dn-accent, #d9557e);
  color: #fff;
  font-size: 11px;
  font-weight: 650;
}

.dn-msg-user-name {
  color: var(--dn-muted, #6b7280);
  font-size: 12px;
  font-weight: 600;
}
</style>
