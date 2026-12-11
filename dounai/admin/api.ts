import { API_BASE } from '../src/api';
import type {
  ModelPrice,
  ModelPriceInput,
  ProviderInfo,
  ProviderInput,
  RequestDetail,
  RequestPage,
  SettingsInfo,
  ThreadDetail,
  ThreadSummary,
  UsageResponse,
} from './types';

export class ApiError extends Error {
  readonly status: number;
  readonly body: unknown;

  constructor(status: number, body: unknown) {
    super(`API ${status}`);
    this.status = status;
    this.body = body;
  }
}

let unauthorizedHandler: (() => void) | null = null;

/** 由 AppShell 注册：非登录 / 非 me 的 401 统一回登录页。 */
export function setUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedHandler = handler;
}

async function req<T>(path: string, opts: { method?: string; body?: unknown } = {}): Promise<T> {
  const init: RequestInit = {
    method: opts.method ?? 'GET',
    // 前后端分离时管理会话 Cookie 需跨站携带；同源/代理场景下行为不变
    credentials: 'include',
  };
  if (opts.body !== undefined) {
    init.headers = { 'content-type': 'application/json' };
    init.body = JSON.stringify(opts.body);
  }
  const res = await fetch(`${API_BASE}${path}`, init);
  let body: unknown = undefined;
  try {
    body = await res.json();
  } catch {
    /* 空响应体 */
  }
  // 登录失败与启动探测（me）的 401 由调用方处理，不能当成会话过期。
  if (res.status === 401 && path !== '/admin/api/login' && path !== '/admin/api/me') {
    unauthorizedHandler?.();
  }
  if (!res.ok) throw new ApiError(res.status, body);
  return body as T;
}

export const api = {
  login: (password: string) => req<{ ok: boolean }>('/admin/api/login', { method: 'POST', body: { password } }),
  logout: () => req<{ ok: boolean }>('/admin/api/logout', { method: 'POST', body: {} }),
  me: () => req<{ ok: boolean }>('/admin/api/me'),

  threads: () => req<{ threads: ThreadSummary[] }>('/admin/api/threads'),
  thread: (id: string) => req<ThreadDetail>(`/admin/api/threads/${id}`),
  /** 删除会话（消息与请求记录一并删除） */
  deleteThread: (id: string) =>
    req<{ ok: boolean; failedJobs: number }>(`/admin/api/threads/${id}`, { method: 'DELETE' }),
  /** 批量删除会话；单次最多 500 条 */
  deleteThreads: (ids: string[]) =>
    req<{ ok: boolean; deleted: number; failedJobs: number }>('/admin/api/threads', {
      method: 'DELETE',
      body: { ids },
    }),
  /** 拉黑 / 解除拉黑会话；被拉黑会话在网关入口直接收到 403 */
  blacklistThread: (id: string, blacklisted: boolean) =>
    req<{ ok: boolean; blacklisted: boolean }>(`/admin/api/threads/${id}/blacklist`, {
      method: 'POST',
      body: { blacklisted },
    }),

  /** 请求监控：分页 + 状态/协议/关键词/时间范围过滤 */
  requests: (params: {
    limit: number;
    offset: number;
    status?: string;
    protocol?: string;
    q?: string;
    from?: number;
    to?: number;
  }) => {
    const qs = new URLSearchParams();
    qs.set('limit', String(params.limit));
    qs.set('offset', String(params.offset));
    if (params.status) qs.set('status', params.status);
    if (params.protocol) qs.set('protocol', params.protocol);
    if (params.q) qs.set('q', params.q);
    if (params.from) qs.set('from', String(params.from));
    if (params.to) qs.set('to', String(params.to));
    return req<RequestPage>(`/admin/api/requests?${qs.toString()}`);
  },
  request: (id: string) => req<RequestDetail>(`/admin/api/requests/${id}`),

  /** 用量统计：汇总 + 按天时序 + 按模型/厂商/来源分组 */
  usage: (params: { from?: number; to?: number } = {}) => {
    const qs = new URLSearchParams();
    if (params.from) qs.set('from', String(params.from));
    if (params.to) qs.set('to', String(params.to));
    const query = qs.toString();
    return req<UsageResponse>(`/admin/api/usage${query ? `?${query}` : ''}`);
  },

  /** 模型单价表（每百万 token） */
  modelPrices: () => req<{ prices: ModelPrice[] }>('/admin/api/model-prices'),
  createModelPrice: (input: ModelPriceInput) =>
    req<{ price: ModelPrice }>('/admin/api/model-prices', { method: 'POST', body: input }),
  updateModelPrice: (id: string, patch: Partial<ModelPriceInput>) =>
    req<{ price: ModelPrice }>(`/admin/api/model-prices/${id}`, { method: 'PATCH', body: patch }),
  deleteModelPrice: (id: string) =>
    req<{ ok: boolean }>(`/admin/api/model-prices/${id}`, { method: 'DELETE' }),

  settings: () => req<SettingsInfo>('/admin/api/settings'),
  patchSettings: (patch: {
    defaultTimeoutMs?: number;
    defaultProviderId?: string;
    pageRateLimit?: number;
    adminPassword?: string;
    currentPassword?: string;
    sensitiveWords?: string;
    sensitiveFilterEnabled?: boolean;
    memoryEnabled?: boolean;
    providerProtocol?: 'anthropic' | 'openai';
    providerMaxTokens?: number;
  }) => req<SettingsInfo & { ok: boolean }>('/admin/api/settings', { method: 'PATCH', body: patch }),
  /** 重新生成全局调用方 Key；旧 Key 立即失效 */
  regenerateCallerKey: () => req<{ callerKey: string }>('/admin/api/caller-key', { method: 'POST', body: {} }),

  providers: () => req<{ providers: ProviderInfo[] }>('/admin/api/providers'),
  createProvider: (input: ProviderInput) =>
    req<{ provider: ProviderInfo }>('/admin/api/providers', { method: 'POST', body: input }),
  updateProvider: (id: string, patch: Partial<ProviderInput>) =>
    req<{ provider: ProviderInfo }>(`/admin/api/providers/${id}`, { method: 'PATCH', body: patch }),
  deleteProvider: (id: string) => req<{ ok: boolean }>(`/admin/api/providers/${id}`, { method: 'DELETE' }),
  testProvider: (id: string) =>
    req<{ ok: boolean; latencyMs: number; preview: string }>(`/admin/api/providers/${id}/test`, {
      method: 'POST',
      body: {},
    }),
};
