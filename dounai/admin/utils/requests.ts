import { localDateTimeToMs } from '../../src/utils/format';

export interface RequestFilterState {
  status: string;
  protocol: string;
  q: string;
  from: string;
  to: string;
}

export interface RequestParams {
  limit: number;
  offset: number;
  status?: string;
  protocol?: string;
  q?: string;
  from?: number;
  to?: number;
}

export function requestParams(
  filters: RequestFilterState,
  offset: number,
  limit: number,
): RequestParams {
  const params: RequestParams = { limit, offset };
  if (filters.status !== '') params.status = filters.status;
  if (filters.protocol !== '') params.protocol = filters.protocol;
  const keyword = filters.q.trim();
  if (keyword !== '') params.q = keyword;
  const from = localDateTimeToMs(filters.from);
  if (from !== undefined) params.from = from;
  const to = localDateTimeToMs(filters.to);
  if (to !== undefined) params.to = to;
  return params;
}

/** 过滤后当前页为空时，回退到有数据的最后一页。 */
export function fallbackOffset(total: number, offset: number, limit: number): number {
  if (total <= 0) return 0;
  const lastOffset = Math.max(0, Math.floor((total - 1) / limit) * limit);
  return offset > lastOffset ? lastOffset : offset;
}

export function pageInfo(
  total: number,
  offset: number,
  limit: number,
): { page: number; pages: number; canPrev: boolean; canNext: boolean } {
  const pages = Math.max(1, Math.ceil(total / limit));
  const page = Math.min(pages, Math.floor(offset / limit) + 1);
  return { page, pages, canPrev: offset > 0, canNext: offset + limit < total };
}
