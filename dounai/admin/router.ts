import { selectThread, setView, state } from './store';
import type { AdminView } from './types';

export interface AdminRoute {
  view: AdminView;
  threadId: string | null;
}

export const DEFAULT_ROUTE: AdminRoute = { view: 'threads', threadId: null };

const VIEWS: AdminView[] = ['threads', 'requests', 'usage', 'settings'];

export function parseHash(hash: string): AdminRoute {
  const raw = hash.replace(/^#\/?/, '');
  if (raw === '') return { ...DEFAULT_ROUTE };
  const [first, ...rest] = raw.split('/');
  if (!VIEWS.includes(first as AdminView)) return { ...DEFAULT_ROUTE };
  const view = first as AdminView;
  const id = view === 'threads' && rest.length > 0 && rest.join('/') !== ''
    ? decodeURIComponent(rest.join('/'))
    : null;
  return { view, threadId: id };
}

export function routeHash(view: AdminView, threadId: string | null = null): string {
  if (view === 'threads' && threadId !== null && threadId !== '') {
    return `#/threads/${encodeURIComponent(threadId)}`;
  }
  return `#/${view}`;
}

export function routeTitle(view: AdminView): string {
  if (view === 'requests') return '请求';
  if (view === 'usage') return '用量';
  if (view === 'settings') return '设置';
  return '会话';
}

/** 视图统一通过它切页/开会话，不直接写 location。 */
export function navigate(view: AdminView, threadId: string | null = null): void {
  const hash = routeHash(view, threadId);
  if (location.hash !== hash) history.pushState(null, '', hash);
  setView(view);
  if (view === 'threads' && threadId !== null && threadId !== '') {
    void selectThread(threadId);
  } else if (view === 'threads') {
    state.selectedId = null;
    state.detail = null;
  }
}

/** 启动 / popstate 的只读入口：按 hash 恢复视图与选中会话。 */
export async function applyRoute(route: AdminRoute): Promise<void> {
  setView(route.view);
  if (route.view !== 'threads') return;
  if (route.threadId !== null) {
    await selectThread(route.threadId);
    // 深链指向已删除的会话：回到列表，避免 hash 与内容不一致
    if (state.selectedId === null) history.replaceState(null, '', '#/threads');
  } else if (state.selectedId !== null) {
    state.selectedId = null;
    state.detail = null;
  }
}
