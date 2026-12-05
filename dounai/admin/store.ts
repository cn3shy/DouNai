import { reactive } from 'vue';
import { ApiError, api } from './api';
import type {
  AdminView,
  ProviderInfo,
  ProviderInput,
  RequestDetail,
  RequestPage,
  SettingsInfo,
  ThreadDetail,
  ThreadSummary,
} from './types';

export const state = reactive({
  booting: true,
  authed: false,
  loginError: '',
  threads: [] as ThreadSummary[],
  selectedId: null as string | null,
  detail: null as ThreadDetail | null,
  settings: null as SettingsInfo | null,
  providers: [] as ProviderInfo[],
  /** 当前顶层视图；hash 路由由 AppShell 负责。 */
  view: 'threads' as AdminView,
  /** 顶带右侧的状态行，由各视图写入。 */
  statusText: '',
});

export function setView(view: AdminView): void {
  state.view = view;
  state.statusText = '';
}

export function setStatusText(text: string): void {
  state.statusText = text;
}

export async function bootstrap(): Promise<void> {
  try {
    await api.me();
    state.authed = true;
    await Promise.all([refreshThreads(), refreshSettings(), refreshProviders()]);
  } catch {
    state.authed = false;
  } finally {
    state.booting = false;
  }
}

export async function login(password: string): Promise<void> {
  state.loginError = '';
  try {
    await api.login(password);
    state.authed = true;
    await Promise.all([refreshThreads(), refreshSettings(), refreshProviders()]);
  } catch (err) {
    if (err instanceof ApiError && err.status === 429) {
      state.loginError = '尝试次数过多，请 1 分钟后再试';
    } else if (err instanceof ApiError && err.status === 401) {
      state.loginError = '密码错误';
    } else {
      state.loginError = '连接失败，请检查服务是否在运行';
    }
  }
}

export async function logout(): Promise<void> {
  try {
    await api.logout();
  } catch {
    /* ignore */
  }
  state.authed = false;
  state.threads = [];
  state.detail = null;
  state.selectedId = null;
}

/**
 * 刷新竞态护栏：连续操作时两次请求的响应可能乱序返回，只接受最后一次发出的请求结果。
 */
let threadsSeq = 0;

export async function refreshThreads(): Promise<void> {
  const seq = ++threadsSeq;
  try {
    const { threads } = await api.threads();
    if (seq !== threadsSeq) return;
    state.threads = threads;
  } catch (err) {
    if (err instanceof ApiError && err.status === 401) handleSessionExpired();
  }
}

export async function refreshSettings(): Promise<void> {
  try {
    state.settings = await api.settings();
  } catch {
    /* ignore */
  }
}

export async function refreshProviders(): Promise<void> {
  try {
    const { providers } = await api.providers();
    state.providers = providers;
  } catch {
    /* ignore */
  }
}

export async function selectThread(id: string): Promise<void> {
  state.selectedId = id;
  await refreshDetail();
}

let detailSeq = 0;

export async function refreshDetail(): Promise<void> {
  if (state.selectedId === null) {
    state.detail = null;
    return;
  }
  const id = state.selectedId;
  const seq = ++detailSeq;
  try {
    const detail = await api.thread(id);
    if (seq !== detailSeq || state.selectedId !== id) return;
    state.detail = detail;
  } catch (err) {
    if (seq !== detailSeq) return;
    if (err instanceof ApiError && err.status === 404) {
      state.selectedId = null;
      state.detail = null;
    }
  }
}

/** 删除会话（不可恢复）。删掉的正是当前选中会话时，顺手把右侧清空。 */
export async function deleteThread(id: string): Promise<void> {
  await api.deleteThread(id);
  if (state.selectedId === id) {
    state.selectedId = null;
    state.detail = null;
  }
  await refreshThreads();
}

/** 批量删除会话；当前选中会话在删除范围内时一并清空右侧详情。 */
export async function deleteThreads(ids: string[]): Promise<{ deleted: number; failedJobs: number }> {
  const res = await api.deleteThreads(ids);
  if (state.selectedId !== null && ids.includes(state.selectedId)) {
    state.selectedId = null;
    state.detail = null;
  }
  await refreshThreads();
  return { deleted: res.deleted, failedJobs: res.failedJobs };
}

/** 请求监控列表；参数与后端 /admin/api/requests 对齐。 */
export async function fetchRequests(params: {
  limit: number;
  offset: number;
  status?: string;
  protocol?: string;
  q?: string;
  from?: number;
  to?: number;
}): Promise<RequestPage> {
  return api.requests(params);
}

/** 单条请求详情：完整请求 JSON 与回复内容。 */
export async function fetchRequestDetail(id: string): Promise<RequestDetail> {
  return api.request(id);
}

/** 拉黑 / 解除拉黑会话；被拉黑会话的新请求会在网关入口直接被拒绝。 */
export async function blacklistThread(id: string, blacklisted: boolean): Promise<void> {
  await api.blacklistThread(id, blacklisted);
  const summary = state.threads.find((t) => t.id === id);
  if (summary !== undefined) summary.blacklisted = blacklisted;
  if (state.detail?.thread.id === id) state.detail.thread.blacklisted = blacklisted;
}

/** 重新生成全局调用方 Key；旧 Key 立即失效，所有调用方都要改配置 */
export async function regenerateKey(): Promise<string> {
  const { callerKey } = await api.regenerateCallerKey();
  if (state.settings !== null) state.settings.callerKey = callerKey;
  return callerKey;
}

function applySettings(s: SettingsInfo): void {
  state.settings = {
    defaultTimeoutMs: s.defaultTimeoutMs,
    defaultProviderId: s.defaultProviderId,
    pageRateLimit: s.pageRateLimit,
    callerKey: s.callerKey,
    sensitiveWords: s.sensitiveWords,
    sensitiveFilterEnabled: s.sensitiveFilterEnabled,
    memoryEnabled: s.memoryEnabled,
    providerProtocol: s.providerProtocol,
    providerMaxTokens: s.providerMaxTokens,
  };
}

/** 把后端错误体翻译成可展示的中文；服务端给了 message 就直接用 */
function apiErrorMessage(err: unknown, fallback: string): string {
  if (err instanceof ApiError) {
    const body = err.body as { error?: string; message?: string } | undefined;
    if (typeof body?.message === 'string' && body.message !== '') return body.message;
    const messages: Record<string, string> = {
      wrong_current_password: '当前密码不正确',
      password_too_short: '新密码至少 6 位',
      invalid_timeout: '超时必须是正数（毫秒）',
      invalid_default_provider: '默认厂商设置不合法',
      invalid_page_rate_limit: '频率限制必须是 0–1000 的整数',
      invalid_provider_protocol: '上游协议只能是 anthropic 或 openai',
      invalid_provider_max_tokens: '输出上限必须是 1–32768 的整数',
      provider_exists: '已存在同名厂商',
      invalid_name: '别名不能为空',
      invalid_base_url: '接口地址不合法',
      invalid_model: '模型名不能为空',
      invalid_api_key: 'API Key 不能为空',
      not_found: '对象不存在',
    };
    const code = body?.error ?? '';
    if (messages[code] !== undefined) return messages[code]!;
  }
  return fallback;
}

export async function updateSettings(patch: {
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
}): Promise<{ ok: boolean; error?: string }> {
  try {
    const res = await api.patchSettings(patch);
    applySettings(res);
    return { ok: true };
  } catch (err) {
    return { ok: false, error: apiErrorMessage(err, '保存失败') };
  }
}

// ---- 厂商配置 ----

export async function saveProvider(
  input: ProviderInput,
  id?: string,
): Promise<{ ok: boolean; error?: string }> {
  try {
    if (id === undefined) await api.createProvider(input);
    else await api.updateProvider(id, input);
    await refreshProviders();
    return { ok: true };
  } catch (err) {
    return { ok: false, error: apiErrorMessage(err, '保存失败') };
  }
}

export async function removeProvider(id: string): Promise<{ ok: boolean; error?: string }> {
  try {
    await api.deleteProvider(id);
    await Promise.all([refreshProviders(), refreshSettings()]);
    return { ok: true };
  } catch (err) {
    return { ok: false, error: apiErrorMessage(err, '删除失败') };
  }
}

export async function testProvider(
  id: string,
): Promise<{ ok: boolean; latencyMs?: number; preview?: string; error?: string }> {
  try {
    const res = await api.testProvider(id);
    return { ok: true, latencyMs: res.latencyMs, preview: res.preview };
  } catch (err) {
    return { ok: false, error: apiErrorMessage(err, '测试失败') };
  }
}

function handleSessionExpired(): void {
  state.authed = false;
  state.loginError = '会话已过期，请重新登录';
}
