import { computed, reactive, ref } from 'vue';
import {
  StreamError,
  deleteConversationApi,
  fetchConfig,
  fetchConversation,
  fetchConversations,
  importConversations,
  streamChat,
  type ModelOption,
} from './api';
import { clearLegacyConversations, loadLegacyConversations } from './storage';
import type { ChatMessage, Conversation, PendingImage } from './types';

interface ChatState {
  conversations: Conversation[];
  currentId: string | null;
  streaming: boolean;
  model: string;
  /** 豆奶页可选模型；空 = 隐藏选择器（后端没配厂商）。 */
  models: ModelOption[];
  /** 后端配置了 SearXNG 时开放联网搜索。 */
  webSearchAvailable: boolean;
  webSearch: boolean;
  /** 首屏会话加载中；货架与欢迎屏显示骨架。 */
  booting: boolean;
  /** 桌面端历史货架是否展开；偏好记在 localStorage。 */
  shelfOpen: boolean;
  /** 服务端会话列表上限 200，返回满额时页面标注「最近 200 条」。 */
  conversationLimitReached: boolean;
}

/** 每条消息最多重试次数，超过后前端会拒绝再次生成。 */
export const MAX_RETRIES = 3;

/** 访客选的模型别名记在 localStorage，新一轮对话沿用。 */
const LS_MODEL = 'dounai.model';
const LS_WEB_SEARCH = 'dounai.websearch';
const LS_SHELF = 'dounai.shelfOpen';

function readShelfOpen(): boolean {
  try {
    const raw = localStorage.getItem(LS_SHELF);
    if (raw === '1') return true;
    if (raw === '0') return false;
  } catch {
    /* 隐私模式等场景下不可读，走默认 */
  }
  return typeof window !== 'undefined' && window.matchMedia('(min-width: 1180px)').matches;
}

/** 全局轻提示，由 App.vue 渲染为 toast。 */
export const notice = ref('');
export const noticeKind = ref<'info' | 'danger'>('info');

let noticeTimer: ReturnType<typeof setTimeout> | null = null;

function showNotice(message: string, kind: 'info' | 'danger' = 'info'): void {
  notice.value = message;
  noticeKind.value = kind;
  if (noticeTimer !== null) clearTimeout(noticeTimer);
  noticeTimer = setTimeout(() => {
    notice.value = '';
    noticeKind.value = 'info';
  }, 2500);
}

export function notify(message: string, kind: 'info' | 'danger' = 'info'): void {
  showNotice(message, kind);
}

export const state = reactive<ChatState>({
  conversations: [],
  currentId: null,
  streaming: false,
  model: '',
  models: [],
  webSearchAvailable: false,
  webSearch: false,
  booting: true,
  shelfOpen: readShelfOpen(),
  conversationLimitReached: false,
});

export function setShelfOpen(value: boolean): void {
  state.shelfOpen = value;
  try {
    localStorage.setItem(LS_SHELF, value ? '1' : '0');
  } catch {
    /* 隐私模式等场景下不可写，忽略 */
  }
}

export function toggleShelf(): void {
  setShelfOpen(!state.shelfOpen);
}

export const currentConversation = computed<Conversation | null>(() =>
  state.conversations.find((c) => c.id === state.currentId) ?? null);

let abortCtl: AbortController | null = null;

function uid(): string {
  return Date.now().toString(36) + Math.random().toString(36).slice(2, 7);
}

/** 每个会话一个服务端 id；新会话在首次发送后由响应头回填。 */
const PENDING_ID = '';

function readStored(key: string): string {
  try {
    return localStorage.getItem(key) ?? '';
  } catch {
    return '';
  }
}

function writeStored(key: string, value: string): void {
  try {
    localStorage.setItem(key, value);
  } catch {
    /* 隐私模式等场景下不可写，忽略 */
  }
}

/**
 * 启动：拉模型列表与历史会话；若本地还有旧版（localStorage + IndexedDB）会话
 * 且服务端为空，一次性导入并清理旧数据。
 */
export async function initConversations(): Promise<void> {
  state.booting = true;
  try {
    const config = await fetchConfig();
    state.models = config.models;
    state.webSearchAvailable = config.webSearch;
    state.webSearch = config.webSearch && readStored(LS_WEB_SEARCH) === '1';

    const saved = readStored(LS_MODEL);
    state.model = config.models.some((m) => m.alias === saved)
      ? saved
      : (config.models[0]?.alias ?? '');

    let list = await fetchConversations();
    state.conversationLimitReached = list.length >= 200;
    if (list.length === 0) {
      const legacy = await loadLegacyConversations();
      if (legacy.length > 0) {
        try {
          await importConversations(legacy);
          await clearLegacyConversations();
          list = await fetchConversations();
          state.conversationLimitReached = list.length >= 200;
        } catch {
          /* 迁移失败保留旧数据，下次启动再试 */
        }
      }
    }
    state.conversations = list.map((summary) => ({
      id: summary.id,
      title: summary.title,
      model: summary.model,
      createdAt: summary.createdAt,
      updatedAt: summary.updatedAt,
      lastMessage: summary.lastMessage,
      messages: [],
      loaded: false,
    }));
  } finally {
    state.booting = false;
  }
}

export function newChat(): void {
  state.currentId = null;
}

export async function selectConversation(id: string): Promise<void> {
  state.currentId = id;
  const conversation = state.conversations.find((c) => c.id === id);
  if (conversation === undefined) return;
  if (conversation.model !== '' && state.models.some((m) => m.alias === conversation.model)) {
    state.model = conversation.model;
  }
  if (conversation.loaded) return;
  try {
    const detail = await fetchConversation(id);
    conversation.title = detail.title;
    conversation.model = detail.model;
    conversation.createdAt = detail.createdAt;
    conversation.updatedAt = detail.updatedAt;
    conversation.messages = detail.messages.map((message) => ({
      role: message.role,
      content: message.content,
      reasoning: message.reasoning === '' ? undefined : message.reasoning,
      images: message.images.length === 0 ? undefined : message.images,
    }));
    conversation.loaded = true;
    if (detail.model !== '' && state.models.some((m) => m.alias === detail.model)) {
      state.model = detail.model;
    }
  } catch (error) {
    showNotice(error instanceof Error ? error.message : '会话加载失败');
  }
}

export function selectModel(alias: string): void {
  state.model = alias;
  writeStored(LS_MODEL, alias);
  const conversation = currentConversation.value;
  if (conversation !== null) conversation.model = alias;
}

export function toggleWebSearch(): void {
  if (!state.webSearchAvailable) return;
  state.webSearch = !state.webSearch;
  writeStored(LS_WEB_SEARCH, state.webSearch ? '1' : '0');
}

export async function deleteConversation(id: string): Promise<void> {
  if (id !== PENDING_ID) {
    try {
      await deleteConversationApi(id);
    } catch (error) {
      showNotice(error instanceof Error ? error.message : '删除失败');
      return;
    }
  }
  state.conversations = state.conversations.filter((c) => c.id !== id);
  if (state.currentId === id) state.currentId = null;
}

function touch(conversation: Conversation): void {
  conversation.updatedAt = Date.now();
  const index = state.conversations.indexOf(conversation);
  if (index > 0) {
    state.conversations.splice(index, 1);
    state.conversations.unshift(conversation);
  }
}

function lastUser(conversation: Conversation): ChatMessage | null {
  for (let i = conversation.messages.length - 1; i >= 0; i--) {
    if (conversation.messages[i]!.role === 'user') return conversation.messages[i]!;
  }
  return null;
}

function sameImages(a: string[], b: string[]): boolean {
  return a.length === b.length && a.every((value, index) => value === b[index]);
}

/**
 * 发送一条消息：消息与上下文都存服务端；这里只把新消息和模型选择发过去。
 * 返回 false 表示没有发送（空内容 / 正在流式 / 重复内容）。
 */
export async function send(text: string, images?: PendingImage[]): Promise<boolean> {
  const trimmed = text.trim();
  const dataUrls = (images ?? []).map((image) => image.dataUrl);
  if ((trimmed === '' && dataUrls.length === 0) || state.streaming) return false;

  let conversation = currentConversation.value;
  if (conversation === null) {
    conversation = {
      id: PENDING_ID,
      title: '',
      model: state.model,
      createdAt: Date.now(),
      updatedAt: Date.now(),
      messages: [],
      loaded: true,
    };
    state.conversations.unshift(conversation);
    state.currentId = conversation.id;
    // unshift 后必须从响应式数组取回代理对象；否则流式写入的是原始对象，
    // 新会话首条（尤其是带搜索工具、正文很晚才到）不会触发 Vue 更新。
    conversation = currentConversation.value ?? conversation;
  }

  const previous = lastUser(conversation);
  if (previous !== null && previous.content === trimmed
      && sameImages(previous.images ?? [], dataUrls)) {
    showNotice('不能重复发送相同的内容');
    return false;
  }

  conversation.messages.push({
    role: 'user',
    content: trimmed,
    images: dataUrls.length > 0 ? dataUrls : undefined,
  });
  if (conversation.title === '') conversation.title = ConversationTitle(trimmed);
  conversation.lastMessage = trimmed === '' ? '[图片]' : trimmed;
  touch(conversation);

  await generate(conversation, false, trimmed, dataUrls);
  return true;
}

function ConversationTitle(content: string): string {
  const normalized = content.replace(/\s+/g, ' ').trim();
  if (normalized === '') return '[图片]';
  return Array.from(normalized).slice(0, 20).join('');
}

async function generate(
  conversation: Conversation,
  regenerate: boolean,
  content: string,
  images: string[],
): Promise<void> {
  conversation.messages.push({ role: 'assistant', content: '', reasoning: '' });
  // 必须从 reactive 数组取回代理对象：直接持有原始对象引用的写入不会触发 Vue 更新
  const placeholder = conversation.messages[conversation.messages.length - 1]!;

  state.streaming = true;
  abortCtl = new AbortController();
  const controller = abortCtl;

  try {
    const outcome = await streamChat({
      conversationId: conversation.id === PENDING_ID ? undefined : conversation.id,
      content: regenerate ? undefined : content,
      images: regenerate ? undefined : images,
      model: state.model,
      regenerate,
      webSearch: state.webSearch && state.webSearchAvailable,
    }, {
      onDelta(nextContent, nextReasoning) {
        placeholder.content = nextContent;
        placeholder.reasoning = nextReasoning;
      },
    }, controller.signal);

    if (outcome.conversationId !== '' && conversation.id === PENDING_ID) {
      conversation.id = outcome.conversationId;
      if (state.currentId === PENDING_ID) state.currentId = outcome.conversationId;
    }

    // 敏感词拦截：不展示任何回复，连占位消息一起移除
    if (outcome.status === 'blocked') {
      const index = conversation.messages.indexOf(placeholder);
      if (index >= 0) conversation.messages.splice(index, 1);
      state.streaming = false;
      abortCtl = null;
      showNotice('消息未发送：内容未通过站点规则', 'danger');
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
  } else {
    conversation.lastMessage = placeholder.content;
    touch(conversation);
  }
  state.streaming = false;
  abortCtl = null;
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
  const target = lastUser(conversation);
  if (target === null) return;
  if (conversation.id === PENDING_ID) {
    showNotice('消息还没有发送成功，请重新发送');
    return;
  }
  if ((target.retries ?? 0) >= MAX_RETRIES) {
    showNotice(`每条消息最多重试 ${MAX_RETRIES} 次`);
    return;
  }
  target.retries = (target.retries ?? 0) + 1;
  void generate(conversation, true, '', []);
}
