import type { AdminView, ThreadSummary } from '../types';

export interface PageResult {
  view: AdminView;
  label: string;
}

export const PAGE_RESULTS: PageResult[] = [
  { view: 'threads', label: '会话' },
  { view: 'requests', label: '请求' },
  { view: 'usage', label: '用量' },
  { view: 'settings', label: '设置' },
];

/** 命令面板的会话搜索：标题前缀优先，其余按更新时间；最多 8 条。 */
export function matchThreads(threads: ThreadSummary[], query: string, limit = 8): ThreadSummary[] {
  const keyword = query.trim().toLowerCase();
  if (keyword === '') return threads.slice(0, limit);

  const ranked: Array<{ thread: ThreadSummary; rank: number }> = [];
  for (const thread of threads) {
    const title = (thread.title || '').toLowerCase();
    const source = `${thread.sourceClient} ${thread.sourceIp}`.toLowerCase();
    if (title.startsWith(keyword)) ranked.push({ thread, rank: 0 });
    else if (title.includes(keyword)) ranked.push({ thread, rank: 1 });
    else if (source.includes(keyword)) ranked.push({ thread, rank: 2 });
  }

  ranked.sort((a, b) => (a.rank - b.rank) || (b.thread.updatedAt - a.thread.updatedAt));
  return ranked.slice(0, limit).map((item) => item.thread);
}
