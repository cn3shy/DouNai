<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue';
import { MAX_IMAGES_PER_MESSAGE, fileToDataUrl } from '../images';
import { notice } from '../store';
import type { PendingImage } from '../types';

const props = defineProps<{
  streaming: boolean;
  webSearch: boolean;
  webSearchAvailable: boolean;
}>();
const emit = defineEmits<{
  send: [text: string, images: PendingImage[]];
  stop: [];
  'toggle-web-search': [];
}>();

const text = ref('');
const textarea = ref<HTMLTextAreaElement | null>(null);
const fileInput = ref<HTMLInputElement | null>(null);
const pending = ref<PendingImage[]>([]);
const dragOver = ref(false);

function autosize(): void {
  const el = textarea.value;
  if (el === null) return;
  el.style.height = 'auto';
  el.style.height = `${Math.min(el.scrollHeight, 180)}px`;
}

function focus(): void {
  textarea.value?.focus();
}

function fill(value: string): void {
  text.value = value;
  void nextTick(() => {
    autosize();
    focus();
  });
}

function canSend(): boolean {
  return text.value.trim() !== '' || pending.value.length > 0;
}

async function addFiles(files: File[] | FileList): Promise<void> {
  const list = Array.from(files).filter((file) => file.size > 0);
  for (const file of list) {
    if (pending.value.length >= MAX_IMAGES_PER_MESSAGE) {
      notice.value = `每条消息最多 ${MAX_IMAGES_PER_MESSAGE} 张图片`;
      return;
    }
    try {
      pending.value.push(await fileToDataUrl(file));
    } catch (error) {
      notice.value = error instanceof Error ? error.message : '图片处理失败';
    }
  }
}

function removeImage(id: string): void {
  const index = pending.value.findIndex((image) => image.id === id);
  if (index >= 0) pending.value.splice(index, 1);
}

function send(): void {
  if (props.streaming) return;
  if (!canSend()) return;
  emit('send', text.value.trim(), pending.value.splice(0));
  text.value = '';
  void nextTick(autosize);
}

function onClick(): void {
  if (props.streaming) emit('stop');
  else send();
}

function onKeydown(event: KeyboardEvent): void {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing && event.keyCode !== 229) {
    event.preventDefault();
    send();
  }
}

/** 粘贴图片：截图后 Ctrl+V 直接进来 */
function onPaste(event: ClipboardEvent): void {
  const files = Array.from(event.clipboardData?.files ?? []);
  const images = files.filter((file) => file.type.startsWith('image/'));
  if (images.length === 0) return;
  event.preventDefault();
  void addFiles(images);
}

function onDrop(event: DragEvent): void {
  dragOver.value = false;
  const files = Array.from(event.dataTransfer?.files ?? []).filter((file) => file.type.startsWith('image/'));
  if (files.length === 0) return;
  event.preventDefault();
  void addFiles(files);
}

onMounted(autosize);

defineExpose({ fill, focus });
</script>

<template>
  <div
    class="composer"
    :class="{ 'drag-over': dragOver }"
    @dragover.prevent="dragOver = true"
    @dragleave="dragOver = false"
    @drop="onDrop"
  >
    <div v-if="pending.length > 0" class="composer-attachments">
      <div v-for="image in pending" :key="image.id" class="attachment">
        <img :src="image.dataUrl" alt="待发送图片" />
        <button class="attachment-remove" title="移除" @click="removeImage(image.id)">×</button>
      </div>
    </div>
    <div class="composer-box">
      <input ref="fileInput" type="file" accept="image/png,image/jpeg,image/webp" multiple hidden @change="addFiles(fileInput?.files ?? [])" />
      <textarea
        ref="textarea"
        v-model="text"
        rows="1"
        placeholder="给豆奶发消息…(Enter 发送,Shift + Enter 换行,可粘贴或拖入图片)"
        @input="autosize"
        @keydown="onKeydown"
        @paste="onPaste"
      ></textarea>
      <div class="composer-actions">
        <button class="btn-attach" title="上传图片（PNG / JPG / WebP，最多 3 张）" @click="fileInput?.click()">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M21.44 11.05l-9.19 9.19a6 6 0 0 1-8.49-8.49l9.19-9.19a4 4 0 0 1 5.66 5.66l-9.2 9.19a2 2 0 0 1-2.83-2.83l8.49-8.48" />
          </svg>
        </button>
        <button
          class="btn-websearch"
          :class="{ active: webSearch }"
          :disabled="!webSearchAvailable"
          :title="webSearchAvailable
            ? (webSearch ? '联网搜索：开（点击关闭）' : '联网搜索：关（点击开启）')
            : '未配置联网搜索'"
          @click="$emit('toggle-web-search')"
        >
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <circle cx="12" cy="12" r="10" />
            <path d="M2 12h20" />
            <path d="M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z" />
          </svg>
        </button>
        <button
          class="btn-send"
          :class="{ streaming }"
          :title="streaming ? '停止生成' : '发送'"
          :disabled="!streaming && !canSend()"
          @click="onClick"
        >
          <svg class="ic-send" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M12 19V5M5 12l7-7 7 7" />
          </svg>
          <svg class="ic-stop" viewBox="0 0 24 24" fill="currentColor">
            <rect x="7" y="7" width="10" height="10" rx="2" />
          </svg>
        </button>
      </div>
    </div>
    <div class="composer-hint">内容由 AI 生成,请注意甄别</div>
  </div>
</template>
