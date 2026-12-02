import type { ChatMessage, Conversation, ImageAttachment } from './types';

/**
 * 会话元数据存 localStorage（沿用旧版 key，历史会话原样保留）；
 * 图片 Blob 存 IndexedDB（base64 会立刻撞爆 localStorage 的 5MB 配额）。
 */
const LS_CONVS = 'dounai.conversations.v1';
const DB_NAME = 'dounai-images';
const STORE = 'images';

/** localStorage 里的持久化形状：图片只存 id。 */
interface StoredMessage extends Omit<ChatMessage, 'images'> {
  images?: Array<{ id: string }>;
}

interface StoredConversation {
  id: string;
  title: string;
  createdAt: number;
  messages: StoredMessage[];
}

function openDb(): Promise<IDBDatabase> {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(DB_NAME, 1);
    request.onupgradeneeded = () => {
      if (!request.result.objectStoreNames.contains(STORE)) {
        request.result.createObjectStore(STORE);
      }
    };
    request.onsuccess = () => { resolve(request.result); };
    request.onerror = () => { reject(request.error ?? new Error('IndexedDB 打开失败')); };
  });
}

function putImage(id: string, blob: Blob): Promise<void> {
  return openDb().then((db) => new Promise<void>((resolve, reject) => {
    const tx = db.transaction(STORE, 'readwrite');
    tx.objectStore(STORE).put(blob, id);
    tx.oncomplete = () => { resolve(); };
    tx.onerror = () => { reject(tx.error ?? new Error('图片写入失败')); };
  }));
}

function getImage(id: string): Promise<Blob | undefined> {
  return openDb().then((db) => new Promise<Blob | undefined>((resolve, reject) => {
    const tx = db.transaction(STORE, 'readonly');
    const request = tx.objectStore(STORE).get(id);
    request.onsuccess = () => { resolve(request.result as Blob | undefined); };
    request.onerror = () => { reject(request.error ?? new Error('图片读取失败')); };
  }));
}

function deleteImages(ids: string[]): Promise<void> {
  if (ids.length === 0) return Promise.resolve();
  return openDb().then((db) => new Promise<void>((resolve) => {
    const tx = db.transaction(STORE, 'readwrite');
    const store = tx.objectStore(STORE);
    for (const id of ids) store.delete(id);
    tx.oncomplete = () => { resolve(); };
    tx.onerror = () => { resolve(); };
  }));
}

export function saveConversations(conversations: Conversation[]): void {
  const stored: StoredConversation[] = conversations.map((conversation) => ({
    ...conversation,
    messages: conversation.messages.map((message) => {
      if (message.images === undefined || message.images.length === 0) {
        const { images: _images, ...rest } = message;
        return rest;
      }
      return { ...message, images: message.images.map((image) => ({ id: image.id })) };
    }),
  }));
  localStorage.setItem(LS_CONVS, JSON.stringify(stored));

  // 附件 Blob 异步入库；失败只丢图不丢会话
  for (const conversation of conversations) {
    for (const message of conversation.messages) {
      for (const image of message.images ?? []) {
        void putImage(image.id, image.blob).catch(() => { /* 忽略 */ });
      }
    }
  }
}

export async function loadConversations(): Promise<Conversation[]> {
  let stored: StoredConversation[] = [];
  try {
    const raw = JSON.parse(localStorage.getItem(LS_CONVS) || '[]');
    if (Array.isArray(raw)) stored = raw as StoredConversation[];
  } catch {
    stored = [];
  }

  // 收集所有图片 id，一次性还原
  const ids = new Set<string>();
  for (const conversation of stored) {
    for (const message of conversation.messages) {
      for (const image of message.images ?? []) ids.add(image.id);
    }
  }
  const blobs = new Map<string, Blob>();
  for (const id of ids) {
    try {
      const blob = await getImage(id);
      if (blob !== undefined) blobs.set(id, blob);
    } catch {
      /* 单张图片缺失不影响会话 */
    }
  }

  return stored.map((conversation) => ({
    ...conversation,
    messages: conversation.messages.map((message) => {
      const images: ImageAttachment[] = [];
      for (const image of message.images ?? []) {
        const blob = blobs.get(image.id);
        if (blob !== undefined) images.push({ id: image.id, blob });
      }
      return images.length > 0 ? { ...message, images } : message;
    }),
  }));
}

/** 删除会话时清理对应的图片 Blob；object URL 一并回收。 */
export function cleanupConversation(conversation: Conversation): void {
  const ids: string[] = [];
  for (const message of conversation.messages) {
    for (const image of message.images ?? []) {
      ids.push(image.id);
      if (image.url !== undefined) URL.revokeObjectURL(image.url);
    }
  }
  void deleteImages(ids).catch(() => { /* 忽略 */ });
}
