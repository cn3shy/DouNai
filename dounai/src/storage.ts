/**
 * 旧版会话迁移：会话元数据在 localStorage（dounai.conversations.v1），
 * 图片 Blob 在 IndexedDB（dounai-images）。迁移完成后这些数据会被清掉。
 * 新版本会话存在服务端，按匿名设备 Cookie 隔离。
 */
import { blobToDataUrl } from './images';

const LS_CONVS = 'dounai.conversations.v1';
const DB_NAME = 'dounai-images';
const STORE = 'images';
/** 与服务端一致：每条消息最多 3 张图。 */
const MAX_IMAGES = 3;

interface LegacyStoredMessage {
  role?: string;
  content?: string;
  images?: Array<{ id: string }>;
}

interface LegacyStoredConversation {
  title?: string;
  createdAt?: number;
  messages?: LegacyStoredMessage[];
}

export interface LegacyImportMessage {
  role: 'user' | 'assistant';
  content: string;
  images: string[];
}

export interface LegacyImportConversation {
  title: string;
  createdAt: number;
  messages: LegacyImportMessage[];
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

/** 读取旧版本地会话并转成服务端导入格式；没有旧数据时返回空数组。 */
export async function loadLegacyConversations(): Promise<LegacyImportConversation[]> {
  let stored: LegacyStoredConversation[] = [];
  try {
    const raw = JSON.parse(localStorage.getItem(LS_CONVS) || '[]');
    if (Array.isArray(raw)) stored = raw as LegacyStoredConversation[];
  } catch {
    return [];
  }
  if (stored.length === 0) return [];

  const result: LegacyImportConversation[] = [];
  for (const conversation of stored) {
    const messages: LegacyImportMessage[] = [];
    for (const message of conversation.messages ?? []) {
      const role = message.role === 'assistant' ? 'assistant' : 'user';
      const content = typeof message.content === 'string' ? message.content : '';
      const images: string[] = [];
      for (const image of message.images ?? []) {
        if (images.length >= MAX_IMAGES) break;
        if (image === null || typeof image.id !== 'string') continue;
        try {
          const blob = await getImage(image.id);
          if (blob !== undefined) images.push(await blobToDataUrl(blob));
        } catch {
          /* 单张图片缺失不影响迁移 */
        }
      }
      if (content === '' && images.length === 0) continue;
      messages.push({ role, content, images });
    }
    if (messages.length === 0) continue;
    result.push({
      title: typeof conversation.title === 'string' ? conversation.title : '',
      createdAt: typeof conversation.createdAt === 'number' ? conversation.createdAt : Date.now(),
      messages,
    });
  }
  return result;
}

/** 迁移成功后清掉旧数据（localStorage + IndexedDB 里的图片 Blob）。 */
export async function clearLegacyConversations(): Promise<void> {
  const ids: string[] = [];
  try {
    const raw = JSON.parse(localStorage.getItem(LS_CONVS) || '[]');
    if (Array.isArray(raw)) {
      for (const conversation of raw as LegacyStoredConversation[]) {
        for (const message of conversation.messages ?? []) {
          for (const image of message.images ?? []) {
            if (image !== null && typeof image.id === 'string') ids.push(image.id);
          }
        }
      }
    }
  } catch {
    /* ignore */
  }
  try {
    localStorage.removeItem(LS_CONVS);
  } catch {
    /* ignore */
  }
  await deleteImages(ids).catch(() => { /* ignore */ });
}
