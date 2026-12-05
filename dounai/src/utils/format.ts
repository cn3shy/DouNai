/** 数字、时间、状态与 JSON 的展示格式化；纯函数，两页共用。 */

export const STATUS_LABELS: Record<string, string> = {
  pending: '进行中',
  completed: '已完成',
  failed: '失败',
  // 人工回复时代的旧记录
  replied: '已回复（旧）',
  timeout: '超时（旧）',
  cancelled: '已取消（旧）',
  superseded: '被替代（旧）',
  dropped: '已丢弃（旧）',
};

export function statusLabel(status: string): string {
  return STATUS_LABELS[status] ?? status;
}

export function formatTokens(n: number | null | undefined): string {
  if (n === null || n === undefined || !Number.isFinite(n)) return '—';
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(2)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return String(n);
}

export function formatCost(value: number | string | undefined, currency: string): string {
  if (value === undefined || value === null || value === '') return '—';
  const n = typeof value === 'string' ? Number(value) : value;
  if (!Number.isFinite(n)) return '—';
  const symbol = currency === 'USD' ? '$' : '¥';
  return symbol + (n >= 0.01 ? n.toFixed(4) : n.toPrecision(3));
}

export function formatDateTime(ts: number): string {
  return new Date(ts).toLocaleString();
}

export function formatClock(ts: number): string {
  const d = new Date(ts);
  const pad = (n: number): string => String(n).padStart(2, '0');
  return `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

export function timeAgo(ts: number, now: number = Date.now()): string {
  const seconds = Math.max(0, Math.floor((now - ts) / 1000));
  if (seconds < 60) return '刚刚';
  if (seconds < 3600) return `${Math.floor(seconds / 60)} 分钟前`;
  if (seconds < 86_400) return `${Math.floor(seconds / 3600)} 小时前`;
  return `${Math.floor(seconds / 86_400)} 天前`;
}

/** '2026-12-05' → '12-05'；用于图表轴标签。 */
export function dayLabel(day: string): string {
  return day.length >= 10 ? day.slice(5) : day;
}

export type DayBucket = 'today' | 'yesterday' | 'week' | 'earlier';

export const DAY_BUCKET_LABELS: Record<DayBucket, '今天' | '昨天' | '本周' | '更早'> = {
  today: '今天',
  yesterday: '昨天',
  week: '本周',
  earlier: '更早',
};

export interface DayGroup<T> {
  bucket: DayBucket;
  label: '今天' | '昨天' | '本周' | '更早';
  items: T[];
}

function startOfLocalDay(ts: number): number {
  const d = new Date(ts);
  return new Date(d.getFullYear(), d.getMonth(), d.getDate()).getTime();
}

/** 按本地日界分组：今天 / 昨天 / 本周（周一 00:00 起）/ 更早；空组不返回。 */
export function groupByDay<T>(
  items: T[],
  getTs: (item: T) => number,
  now: number = Date.now(),
): DayGroup<T>[] {
  const todayStart = startOfLocalDay(now);
  const yesterdayStart = todayStart - 86_400_000;
  const nowDate = new Date(now);
  const mondayOffset = (nowDate.getDay() + 6) % 7;
  const weekStart = new Date(
    nowDate.getFullYear(),
    nowDate.getMonth(),
    nowDate.getDate() - mondayOffset,
  ).getTime();

  const buckets: Record<DayBucket, T[]> = { today: [], yesterday: [], week: [], earlier: [] };
  for (const item of items) {
    const ts = getTs(item);
    if (ts >= todayStart) buckets.today.push(item);
    else if (ts >= yesterdayStart) buckets.yesterday.push(item);
    else if (ts >= weekStart) buckets.week.push(item);
    else buckets.earlier.push(item);
  }

  const order: DayBucket[] = ['today', 'yesterday', 'week', 'earlier'];
  return order
    .filter((bucket) => buckets[bucket].length > 0)
    .map((bucket) => ({ bucket, label: DAY_BUCKET_LABELS[bucket], items: buckets[bucket] }));
}

/** datetime-local 字符串 → epoch 毫秒；非法/空返回 undefined。from 与 to 都用精确时间。 */
export function localDateTimeToMs(value: string): number | undefined {
  if (value === '') return undefined;
  const ms = new Date(value).getTime();
  return Number.isFinite(ms) ? ms : undefined;
}

export function formatJson(raw: string): string {
  if (raw === '') return '';
  try {
    return JSON.stringify(JSON.parse(raw), null, 2);
  } catch {
    return raw;
  }
}
