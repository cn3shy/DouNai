/**
 * 后端 API 地址：前后端分离部署时构建注入 VITE_API_BASE_URL（如 https://api.example.com），
 * 默认空串 = 同源相对路径（开发期走 vite 代理，或前端静态服务自带反代）。
 */
export const API_BASE = (((import.meta.env.VITE_API_BASE_URL as string | undefined) ?? '')
  .trim()
  .replace(/\/+$/, ''));

export interface ModelOption {
  alias: string;
  label: string;
}

export interface AppConfig {
  models: ModelOption[];
  /** 后端配置了 SearXNG 时开放联网搜索。 */
  webSearch: boolean;
}

export interface StreamHandlers {
  onDelta(content: string, reasoning: string): void;
}

export type StreamStatus = 'ok' | 'blocked';

export interface StreamOutcome {
  status: StreamStatus;
  /** 服务端新建的会话 id（仅新会话时返回）。 */
  conversationId: string;
}

/** 服务端在 SSE 流里明确给出的失败原因，区别于网络层错误。 */
export class StreamError extends Error {}

export interface ChatRequest {
  conversationId?: string;
  content?: string;
  images?: string[];
  model?: string;
  regenerate?: boolean;
  webSearch?: boolean;
}

/** 同源 /api/chat：会话存服务端，这里只发本条消息与模型选择。 */
export async function streamChat(
  request: ChatRequest,
  handlers: StreamHandlers,
  signal: AbortSignal,
): Promise<StreamOutcome> {
  const body: Record<string, unknown> = {};
  if (request.conversationId) body.conversationId = request.conversationId;
  if (request.content) body.content = request.content;
  if (request.images && request.images.length > 0) body.images = request.images;
  if (request.model) body.model = request.model;
  if (request.regenerate) body.regenerate = true;
  if (request.webSearch) body.web_search = true;

  const response = await fetch(`${API_BASE}/api/chat`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal,
    credentials: 'include',
  });

  const conversationId = response.headers.get('X-Dounai-Conversation') ?? '';

  // 服务端敏感词拦截：静默丢弃本轮回复
  if (response.headers.get('X-Dounai-Blocked') === '1') {
    try {
      await response.body?.cancel();
    } catch {
      /* 忽略取消流的异常 */
    }
    return { status: 'blocked', conversationId };
  }

  if (!response.ok || response.body === null) {
    let message = `请求失败(${response.status})`;
    try {
      const payload = (await response.json()) as { error?: { message?: string } };
      message = payload.error?.message || message;
    } catch {
      /* 保留默认 */
    }
    throw new Error(message);
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  let content = '';
  let reasoning = '';
  let eventName = '';
  let dataLines: string[] = [];

  /** 处理一个 Anthropic SSE 事件（空行分隔）。 */
  const dispatch = (event: string, payload: string): void => {
    if (payload === '') return;
    let data: {
      type?: string;
      delta?: { type?: string; text?: string; thinking?: string };
      content_block?: { type?: string; text?: string; thinking?: string };
      error?: { message?: string };
    };
    try {
      data = JSON.parse(payload) as typeof data;
    } catch {
      return;
    }
    // 流内错误帧：带着服务端原因直接抛出
    const serverError = data.error?.message;
    if (event === 'error' || data.type === 'error') {
      throw new StreamError(serverError && serverError !== '' ? serverError : '模型暂时不可用，请稍后再试');
    }
    if (event === 'content_block_start' || data.type === 'content_block_start') {
      const block = data.content_block;
      if (block?.type === 'thinking' && typeof block.thinking === 'string' && block.thinking !== '') {
        reasoning += block.thinking;
        handlers.onDelta(content, reasoning);
      }
      if (block?.type === 'text' && typeof block.text === 'string' && block.text !== '') {
        content += block.text;
        handlers.onDelta(content, reasoning);
      }
      return;
    }
    if (event === 'content_block_delta' || data.type === 'content_block_delta') {
      const delta = data.delta;
      if (delta?.type === 'thinking_delta' && typeof delta.thinking === 'string' && delta.thinking !== '') {
        reasoning += delta.thinking;
        handlers.onDelta(content, reasoning);
      }
      if (delta?.type === 'text_delta' && typeof delta.text === 'string' && delta.text !== '') {
        content += delta.text;
        handlers.onDelta(content, reasoning);
      }
    }
  };

  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });

    let newline: number;
    while ((newline = buffer.indexOf('\n')) >= 0) {
      let line = buffer.slice(0, newline);
      buffer = buffer.slice(newline + 1);
      if (line.endsWith('\r')) line = line.slice(0, -1);
      if (line === '') {
        dispatch(eventName, dataLines.join('\n'));
        eventName = '';
        dataLines = [];
      } else if (line.startsWith('event:')) {
        eventName = line.slice(6).trim();
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).trim());
      }
    }
  }
  dispatch(eventName, dataLines.join('\n'));
  return { status: 'ok', conversationId };
}

// ---------------------------------------------------------------- 配置 / 会话

export async function fetchConfig(): Promise<AppConfig> {
  try {
    const response = await fetch(`${API_BASE}/api/config`);
    if (!response.ok) return { models: [], webSearch: false };
    const body = (await response.json()) as { models?: unknown; webSearch?: unknown };
    const models: ModelOption[] = [];
    if (Array.isArray(body.models)) {
      for (const item of body.models) {
        if (item && typeof item === 'object') {
          const record = item as { alias?: unknown; label?: unknown };
          if (typeof record.alias === 'string' && record.alias !== '') {
            models.push({
              alias: record.alias,
              label: typeof record.label === 'string' && record.label !== '' ? record.label : record.alias,
            });
          }
        }
      }
    }
    return { models, webSearch: body.webSearch === true };
  } catch {
    return { models: [], webSearch: false };
  }
}

export interface ConversationSummary {
  id: string;
  title: string;
  model: string;
  createdAt: number;
  updatedAt: number;
  lastMessage: string;
}

export interface ServerMessage {
  role: 'user' | 'assistant';
  content: string;
  reasoning: string;
  images: string[];
  createdAt: number;
}

export interface ConversationDetail {
  id: string;
  title: string;
  model: string;
  createdAt: number;
  updatedAt: number;
  messages: ServerMessage[];
}

async function json<T>(response: Response): Promise<T> {
  if (!response.ok) {
    let message = `请求失败(${response.status})`;
    try {
      const body = (await response.json()) as { error?: { message?: string } };
      message = body.error?.message || message;
    } catch {
      /* 保留默认 */
    }
    throw new Error(message);
  }
  return (await response.json()) as T;
}

export async function fetchConversations(): Promise<ConversationSummary[]> {
  try {
    const body = await json<{ conversations?: ConversationSummary[] }>(
      await fetch(`${API_BASE}/api/conversations`, { credentials: 'include' }));
    return Array.isArray(body.conversations) ? body.conversations : [];
  } catch {
    return [];
  }
}

export async function fetchConversation(id: string): Promise<ConversationDetail> {
  return json<ConversationDetail>(await fetch(`${API_BASE}/api/conversations/${encodeURIComponent(id)}`, {
    credentials: 'include',
  }));
}

export async function deleteConversationApi(id: string): Promise<void> {
  await json<{ ok: boolean }>(await fetch(`${API_BASE}/api/conversations/${encodeURIComponent(id)}`, {
    method: 'DELETE',
    credentials: 'include',
  }));
}

/** 本地旧会话一次性导入；返回导入的会话数。 */
export async function importConversations(
  conversations: Array<{ title: string; createdAt: number; messages: Array<{ role: string; content: string; images: string[] }> }>,
): Promise<number> {
  const body = await json<{ imported?: number }>(await fetch(`${API_BASE}/api/conversations/import`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ conversations }),
    credentials: 'include',
  }));
  return typeof body.imported === 'number' ? body.imported : 0;
}

// ---------------------------------------------------------------- ShyID 登录

export interface CurrentUser {
  sub: string;
  username: string;
  nickname: string;
  avatarUrl: string;
  roles: string[];
  isAdmin: boolean;
}

/** 当前 ShyID 登录用户；未登录（401）返回 null。 */
export async function fetchCurrentUser(): Promise<CurrentUser | null> {
  try {
    const response = await fetch(`${API_BASE}/api/auth/me`, { credentials: 'include' });
    if (!response.ok) return null;
    const body = (await response.json()) as Partial<CurrentUser>;
    if (typeof body.sub !== 'string' || body.sub === '') return null;
    return {
      sub: body.sub,
      username: typeof body.username === 'string' ? body.username : '',
      nickname: typeof body.nickname === 'string' && body.nickname !== '' ? body.nickname : body.username,
      avatarUrl: typeof body.avatarUrl === 'string' ? body.avatarUrl : '',
      roles: Array.isArray(body.roles)
        ? body.roles.filter((role): role is string => typeof role === 'string' && role !== '')
        : ['USER'],
      isAdmin: body.isAdmin === true,
    };
  } catch {
    return null;
  }
}

/** 跳转 ShyID 登录（服务端 302 到授权页）。 */
export function loginRedirect(): void {
  window.location.href = `${API_BASE}/api/auth/login`;
}

/** 退出登录后回到首页（后端会清掉会话 Cookie）。 */
export async function logout(): Promise<void> {
  try {
    await fetch(`${API_BASE}/api/auth/logout`, { method: 'POST', credentials: 'include' });
  } catch {
    /* 忽略网络错误，仍然刷新页面 */
  }
  window.location.reload();
}
