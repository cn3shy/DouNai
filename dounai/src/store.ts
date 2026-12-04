import { computed, reactive, ref } from 'vue';
import { StreamError, fetchModels, streamChat, type ModelOption } from './api';
import { blobToDataUrl } from './images';
import { cleanupConversation, loadConversations, saveConversations } from './storage';
import type { ChatMessage, Conversation, ImageAttachment, PayloadMessage } from './types';

interface ChatState {
  conversations: Conversation[];
  currentId: string | null;
  streaming: boolean;
  model: string;
  /** 豆奶页可选模型；空 = 隐藏选择器（后端没配厂商）。 */
  models: ModelOption[];
}

/** 每条消息最多重试次数，超过后前端与后端都会拒绝再次生成。 */
export const MAX_RETRIES = 3;

/** 访客选的模型别名记在 localStorage，跨会话沿用。 */
const LS_MODEL = 'dounai.model';

/** 全局轻提示，由 App.vue 渲染为 toast。 */
export const notice = ref('');

let noticeTimer: ReturnType<typeof setTimeout> | null = null;

function showNotice(message: string): void {
  notice.value = message;
  if (noticeTimer !== null) clearTimeout(noticeTimer);
  noticeTimer = setTimeout(() => { notice.value = ''; }, 2500);
}

export const state = reactive<ChatState>({
  conversations: [],
  currentId: null,
  streaming: false,
  model: '',
  models: [],
});

/** 启动时恢复本地会话（图片 Blob 在 IndexedDB 里，读取是异步的）。 */
export async function initConversations(): Promise<void> {
  const conversations = await loadConversations();
  state.conversations.push(...conversations);
}

export const currentConversation = computed<Conversation | null>(() =>
  state.conversations.find((c) => c.id === state.currentId) ?? null);

let abortCtl: AbortController | null = null;

function persist(): void {
  saveConversations(state.conversations);
}

function uid(): string {
  return Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
}

export function newChat(): void {
  state.currentId = null;
}

export function selectConversation(id: string): void {
  state.currentId = id;
}

export function selectModel(alias: string): void {
  state.model = alias;
  try {
    localStorage.setItem(LS_MODEL, alias);
  } catch {
    /* 隐私模式等场景下不可写，忽略 */
  }
}

export function deleteConversation(id: string): void {
  const conversation = state.conversations.find((c) => c.id === id);
  state.conversations = state.conversations.filter((c) => c.id !== id);
  if (state.currentId === id) state.currentId = null;
  persist();
  if (conversation !== undefined) cleanupConversation(conversation);
}

function createConversation(): Conversation {
  const conversation: Conversation = {
    id: uid(),
    title: '新对话',
    createdAt: Date.now(),
    messages: [],
  };
  state.conversations.unshift(conversation);
  state.currentId = conversation.id;
  // 必须返回响应式数组中的代理对象：局部持有的原始对象写入不触发 Vue 更新，
  // 首条消息的流式回复会一直空白到重新生成
  return state.conversations[0]!;
}

/**
 * 只发送会话内容；人设提示词由后端 /api/chat 统一注入，前端不持有。
 * 图片窗口：只有最近 2 轮用户消息把图片发给模型（后端同样会截断，双保险），
 * 更早的图片换成 [图片] 占位。
 */
const IMAGE_WINDOW_TURNS = 2;

async function buildPayloadMessages(conversation: Conversation): Promise<PayloadMessage[]> {
  // 从后往前数第几条用户消息
  const userIndexFromEnd = new Map<number, number>();
  let turn = 0;
  for (let i = conversation.messages.length - 1; i >= 0; i--) {
    const message = conversation.messages[i]!;
    if (message.role !== 'user') continue;
    turn++;
    userIndexFromEnd.set(i, turn);
  }

  const messages: PayloadMessage[] = [];
  for (let i = 0; i < conversation.messages.length; i++) {
    const message = conversation.messages[i]!;
    if (message.error || (message.content === '' && (message.images?.length ?? 0) === 0)) continue;
    const inWindow = message.role === 'user' && (userIndexFromEnd.get(i) ?? 0) <= IMAGE_WINDOW_TURNS;
    const images = inWindow ? message.images : undefined;
    if (images === undefined || images.length === 0) {
      messages.push({ role: message.role, content: message.content });
      continue;
    }
    // 带 vision 部件的消息：文本 + 图片按顺序
    const parts: Extract<PayloadMessage['content'], Array<unknown>> = [];
    if (message.content !== '') parts.push({ type: 'text', text: message.content });
    for (const image of images) {
      parts.push({ type: 'image_url', image_url: { url: await blobToDataUrl(image.blob) } });
    }
    messages.push({ role: message.role, content: parts });
  }
  return messages;
}

export async function send(text: string, images?: ImageAttachment[]): Promise<boolean> {
  const trimmed = text.trim();
  const attached = images ?? [];
  if ((trimmed === '' && attached.length === 0) || state.streaming) return false;

  let conversation = currentConversation.value;
  if (conversation === null) conversation = createConversation();

  // 拦截重复内容：不允许与上一条用户消息完全相同（文本与图片都相同）
  for (let i = conversation.messages.length - 1; i >= 0; i--) {
    const message = conversation.messages[i]!;
    if (message.role === 'user') {
      const sameText = message.content === trimmed;
      const lastImages = message.images ?? [];
      const sameImages = attached.length === lastImages.length
        && attached.every((image, index) => image.id === lastImages[index]!.id);
      if (sameText && sameImages) {
        showNotice('不能重复发送相同的内容');
        return false;
      }
      break;
    }
  }

  const isFirst = conversation.messages.length === 0;
  conversation.messages.push({
    role: 'user',
    content: trimmed,
    images: attached.length > 0 ? attached : undefined,
  });
  if (isFirst) {
    conversation.title = (trimmed === '' ? '[图片]' : trimmed).replace(/\s+/g, ' ').slice(0, 20);
  }
  persist();

  await generate(conversation);
  return true;
}

async function generate(conversation: Conversation): Promise<void> {
  conversation.messages.push({ role: 'assistant', content: '', reasoning: '' });
  // 必须从 reactive 数组取回代理对象：直接持有原始对象引用的写入
  // 不会触发 Vue 的依赖更新，界面会一直空白到流结束
  const placeholder = conversation.messages[conversation.messages.length - 1]!;

  state.streaming = true;
  abortCtl = new AbortController();
  const controller = abortCtl;

  try {
    const result = await streamChat(await buildPayloadMessages(conversation), state.model, {
      onDelta(content, reasoning) {
        placeholder.content = content;
        placeholder.reasoning = reasoning;
      },
    }, controller.signal);
    // 敏感词拦截：不展示任何回复，连占位消息一起移除
    if (result === 'blocked') {
      const index = conversation.messages.indexOf(placeholder);
      if (index >= 0) conversation.messages.splice(index, 1);
      state.streaming = false;
      abortCtl = null;
      persist();
      showNotice('内容已拦截，未回复');
      return;
    }
    finish(conversation, placeholder, null);
  } catch (error) {
    const name = (error as { name?: string }).name;
    if (name === 'AbortError') {
      finish(conversation, placeholder, null);
    } else {
      const message = error instanceof Error ? error.message : String(error);
      const prefix = error instanceof StreamError ? '' : '连接失败:';
      finish(conversation, placeholder, `${prefix}${message}`);
    }
  }
}

function finish(conversation: Conversation, placeholder: ChatMessage, errorMessage: string | null): void {
  if (errorMessage !== null) {
    placeholder.error = true;
    placeholder.errorMsg = errorMessage;
    delete placeholder.content;
    delete placeholder.reasoning;
  } else if (!placeholder.content && !placeholder.reasoning) {
    placeholder.error = true;
    placeholder.errorMsg = '上游没有返回任何内容,请检查模型名是否正确。';
    delete placeholder.content;
    delete placeholder.reasoning;
  }
  state.streaming = false;
  abortCtl = null;
  persist();
  void conversation;
}

export function stop(): void {
  abortCtl?.abort();
}

export function regenerate(): void {
  if (state.streaming) return;
  const conversation = currentConversation.value;
  if (conversation === null) return;
  while (conversation.messages.length > 0
    && conversation.messages[conversation.messages.length - 1]!.role === 'assistant') {
    conversation.messages.pop();
  }
  if (conversation.messages.length === 0) {
    persist();
    return;
  }
  // 剩余的最后一条必为用户消息：在其上累计重试次数并限制上限
  const target = conversation.messages[conversation.messages.length - 1]!;
  if (target.role !== 'user') return;
  if ((target.retries ?? 0) >= MAX_RETRIES) {
    showNotice(`每条消息最多重试 ${MAX_RETRIES} 次`);
    return;
  }
  target.retries = (target.retries ?? 0) + 1;
  persist();
  void generate(conversation);
}

/** 启动时拉可选模型列表；记忆里选过的仍可用就恢复它。 */
export async function loadModel(): Promise<void> {
  const models = await fetchModels();
  state.models = models;
  let saved = '';
  try {
    saved = localStorage.getItem(LS_MODEL) ?? '';
  } catch {
    /* ignore */
  }
  if (models.some((m) => m.alias === saved)) {
    state.model = saved;
  } else if (models.length > 0) {
    state.model = models[0]!.alias;
  }
}
