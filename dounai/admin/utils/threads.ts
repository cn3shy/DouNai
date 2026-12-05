import type { Message, ThreadRequest, ThreadSummary } from '../types';

export type ThreadFilter = 'all' | 'page' | 'gateway' | 'blacklisted';

export function filterThreads(
  threads: ThreadSummary[],
  filter: ThreadFilter,
  query: string,
): ThreadSummary[] {
  const keyword = query.trim().toLowerCase();
  return threads.filter((thread) => {
    const hitFilter = filter === 'all'
      || (filter === 'blacklisted' ? thread.blacklisted : thread.origin === filter);
    if (!hitFilter) return false;
    if (keyword === '') return true;
    return [thread.title, thread.sourceClient, thread.sourceIp, thread.lastMessage]
      .some((value) => (value ?? '').toLowerCase().includes(keyword));
  });
}

/** jobId → 厂商展示名；用于给 AI 消息尽力标注来源。 */
export function vendorByJobId(
  requests: Array<Pick<ThreadRequest, 'id' | 'via' | 'providerName'>>,
): Map<string, string> {
  const map = new Map<string, string>();
  for (const request of requests) {
    const vendor = request.providerName || request.via;
    if (vendor !== '') map.set(request.id, vendor);
  }
  return map;
}

export function assistantAttribution(
  message: Pick<Message, 'role' | 'jobId'>,
  vendor: Map<string, string>,
): string {
  if (message.role !== 'assistant') return '';
  const name = message.jobId === null ? undefined : vendor.get(message.jobId);
  return name ? `AI · ${name}` : 'AI';
}
