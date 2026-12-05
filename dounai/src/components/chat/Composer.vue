<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue';
import AppIcon from '../shared/AppIcon.vue';
import { MAX_IMAGES_PER_MESSAGE, fileToDataUrl } from '../../images';
import { notify } from '../../store';
import type { PendingImage } from '../../types';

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
      notify(`每条消息最多 ${MAX_IMAGES_PER_MESSAGE} 张图片`);
      return;
    }
    try {
      pending.value.push(await fileToDataUrl(file));
    } catch (error) {
      notify(error instanceof Error ? error.message : '图片处理失败', 'danger');
    }
  }
}

function onFileChange(): void {
  const input = fileInput.value;
  if (input === null) return;
  void addFiles(input.files ?? []);
  input.value = '';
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
    class="dn-composer"
    :class="{ 'dn-drag-over': dragOver }"
    @dragover.prevent="dragOver = true"
    @dragleave="dragOver = false"
    @drop="onDrop"
  >
    <div v-if="pending.length > 0" class="dn-composer-attachments">
      <div v-for="image in pending" :key="image.id" class="dn-attachment">
        <img :src="image.dataUrl" alt="待发送图片" />
        <button class="dn-attachment-remove" type="button" title="移除" aria-label="移除图片" @click="removeImage(image.id)">
          <AppIcon name="close" :size="11" />
        </button>
      </div>
    </div>

    <div class="dn-composer-box">
      <input ref="fileInput" type="file" accept="image/png,image/jpeg,image/webp" multiple hidden @change="onFileChange" />
      <textarea
        ref="textarea"
        v-model="text"
        rows="1"
        placeholder="给豆奶发消息…"
        aria-label="给豆奶发消息"
        @input="autosize"
        @keydown="onKeydown"
        @paste="onPaste"
      ></textarea>

      <div class="dn-composer-actions">
        <button class="dn-composer-tool" type="button" title="上传图片（PNG / JPG / WebP，最多 3 张）" @click="fileInput?.click()">
          <AppIcon name="paperclip" :size="17" />
          <span class="dn-tool-label">图片</span>
        </button>
        <button
          class="dn-composer-tool"
          :class="{ active: webSearch }"
          type="button"
          :disabled="!webSearchAvailable"
          :title="webSearchAvailable
            ? (webSearch ? '联网搜索：开（点击关闭）' : '联网搜索：关（点击开启）')
            : '未配置联网搜索'"
          @click="$emit('toggle-web-search')"
        >
          <AppIcon name="globe" :size="17" />
          <span class="dn-tool-label">联网</span>
        </button>

        <div class="dn-composer-spacer"></div>

        <button
          class="dn-send"
          :class="{ streaming }"
          type="button"
          :title="streaming ? '停止生成' : '发送'"
          :aria-label="streaming ? '停止生成' : '发送'"
          :disabled="!streaming && !canSend()"
          @click="onClick"
        >
          <AppIcon :name="streaming ? 'stop' : 'send'" :size="18" />
        </button>
      </div>
    </div>

    <div class="dn-composer-hint">
      <span>豆奶也会犯错，请核对重要信息</span>
      <span class="dn-kbd">Enter 发送 · Shift + Enter 换行</span>
    </div>
  </div>
</template>
