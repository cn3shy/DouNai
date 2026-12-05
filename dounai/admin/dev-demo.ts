/**
 * 仅开发环境：通过 /admin.html?demo 打开一套假数据 + 假接口，用于本地演示。
 * 生产构建不会走这个分支。
 */
import { state } from './store';
import type {
  ModelPrice,
  ProviderInfo,
  RequestDetail,
  RequestRecord,
  SettingsInfo,
  ThreadDetail,
  ThreadSummary,
  UsageResponse,
} from './types';

export function installDemo(): void {
  const now = Date.now();

  const threads: ThreadSummary[] = [
    {
      id: 'demo-1',
      title: '帮我写一份本周工作周报',
      protocol: 'openai',
      model: '豆奶-Pro',
      createdAt: now - 86_400_000 * 2,
      updatedAt: now - 3_600_000,
      sourceIp: '10.0.0.12',
      sourceUa: 'Mozilla/5.0 Cherry Studio',
      sourceClient: 'Cherry Studio',
      lastMessage: '好的，我把完成事项、卡点和下周计划整理成三块。',
      blacklisted: false,
      origin: 'gateway',
    },
    {
      id: 'demo-2',
      title: '周末两天短途旅行',
      protocol: 'anthropic',
      model: '豆奶-Pro',
      createdAt: now - 86_400_000 * 5,
      updatedAt: now - 86_400_000 - 7_200_000,
      sourceIp: '10.0.0.31',
      sourceUa: 'Mozilla/5.0 Claude Code',
      sourceClient: 'Claude Code',
      lastMessage: '预算 1000 以内可以走杭州—绍兴这条线。',
      blacklisted: false,
      origin: 'page',
    },
    {
      id: 'demo-3',
      title: '解释一下这段 Rust 代码',
      protocol: 'openai',
      model: '豆奶-Lite',
      createdAt: now - 86_400_000 * 12,
      updatedAt: now - 86_400_000 * 3,
      sourceIp: '10.0.0.44',
      sourceUa: 'Mozilla/5.0 ChatBox',
      sourceClient: 'ChatBox',
      lastMessage: '这段代码的关键在 borrow checker 的生命周期标注。',
      blacklisted: true,
      origin: 'gateway',
    },
    {
      id: 'demo-4',
      title: '以秋天的傍晚为题写一首小诗',
      protocol: 'anthropic',
      model: '豆奶-Pro',
      createdAt: now - 86_400_000 * 20,
      updatedAt: now - 86_400_000 * 8,
      sourceIp: '10.0.0.77',
      sourceUa: 'Mozilla/5.0 Chrome',
      sourceClient: '豆奶页',
      lastMessage: '风把影子拉长，像一封还没写完的信。',
      blacklisted: false,
      origin: 'page',
    },
  ];

  const detail: ThreadDetail = {
    thread: {
      id: 'demo-1',
      title: '帮我写一份本周工作周报',
      protocol: 'openai',
      model: '豆奶-Pro',
      createdAt: now - 86_400_000 * 2,
      updatedAt: now - 3_600_000,
      blacklisted: false,
      sourceIp: '10.0.0.12',
      sourceUa: 'Mozilla/5.0 Cherry Studio',
      sourceClient: 'Cherry Studio',
    },
    messages: [
      {
        id: 'm1',
        role: 'user',
        content: '帮我写一份本周工作周报，内容包括完成事项、遇到的问题和下周计划',
        source: 'api',
        jobId: null,
        createdAt: now - 3_720_000,
        delivered: true,
        via: '',
        images: [],
      },
      {
        id: 'm2',
        role: 'assistant',
        content:
          '好的，我按三块来整理：\n\n## 完成事项\n- 把操作台的用量统计接入了模型单价\n- 修掉了 Anthropic 上游并行工具调用的合并问题\n\n## 遇到的问题\n- 请求监控里 5 秒轮询和展开详情会互相抢状态，暂时在展开时暂停轮询。\n\n## 下周计划\n- 把请求筛选的时间范围改成可保存的预设\n- 补一轮移动端走查',
        source: 'console',
        jobId: 'job-1',
        createdAt: now - 3_600_000,
        delivered: true,
        via: '豆奶-Pro',
        images: [],
      },
    ],
    requests: [
      {
        id: 'job-1',
        status: 'completed',
        model: 'deepseek-chat',
        via: '豆奶-Pro',
        providerName: '豆奶-Pro',
        createdAt: now - 3_600_000,
        inputTokens: 1284,
        outputTokens: 320,
        cacheReadTokens: 512,
        forwardError: null,
        requestPreview: '{"model":"豆奶-Pro","messages":[...]}',
      },
    ],
  };

  const requests: RequestRecord[] = [
    {
      id: 'job-1',
      threadId: 'demo-1',
      threadTitle: '帮我写一份本周工作周报',
      protocol: 'openai',
      mode: 'stream',
      status: 'completed',
      model: '豆奶-Pro',
      createdAt: now - 3_600_000,
      repliedAt: now - 3_590_000,
      via: '豆奶-Pro',
      providerName: '豆奶-Pro',
      sourceIp: '10.0.0.12',
      sourceUa: 'Mozilla/5.0 Cherry Studio',
      sourceClient: 'Cherry Studio',
      requestPreview: '{"model":"豆奶-Pro","messages":[{"role":"user","content":"帮我写一份本周工作周报…"}]}',
      replyPreview: '好的，我按三块来整理：',
      forwardError: null,
    },
    {
      id: 'job-2',
      threadId: 'demo-2',
      threadTitle: '周末两天短途旅行',
      protocol: 'anthropic',
      mode: 'stream',
      status: 'completed',
      model: '豆奶-Pro',
      createdAt: now - 86_400_000,
      repliedAt: now - 86_399_000,
      via: '豆奶-Pro',
      providerName: '豆奶-Pro',
      sourceIp: '10.0.0.31',
      sourceUa: 'Mozilla/5.0 Claude Code',
      sourceClient: 'Claude Code',
      requestPreview: '{"model":"豆奶-Pro","max_tokens":8192,"messages":[…]}',
      replyPreview: '预算 1000 以内可以走杭州—绍兴这条线。',
      forwardError: null,
    },
    {
      id: 'job-3',
      threadId: 'demo-3',
      threadTitle: '解释一下这段 Rust 代码',
      protocol: 'openai',
      mode: 'non_stream',
      status: 'failed',
      model: '豆奶-Lite',
      createdAt: now - 86_400_000 * 2,
      repliedAt: null,
      via: '豆奶-Lite',
      providerName: '豆奶-Lite',
      sourceIp: '10.0.0.44',
      sourceUa: 'Mozilla/5.0 ChatBox',
      sourceClient: 'ChatBox',
      requestPreview: '{"model":"豆奶-Lite","messages":[{"role":"user","content":"解释一下这段 Rust 代码"}]}',
      replyPreview: '',
      forwardError: '上游返回 429：当前请求过多，请稍后再试',
    },
    {
      id: 'job-4',
      threadId: 'demo-4',
      threadTitle: '以秋天的傍晚为题写一首小诗',
      protocol: 'anthropic',
      mode: 'stream',
      status: 'pending',
      model: '豆奶-Pro',
      createdAt: now - 20_000,
      repliedAt: null,
      via: '豆奶-Pro',
      providerName: '豆奶-Pro',
      sourceIp: '10.0.0.77',
      sourceUa: 'Mozilla/5.0 Chrome',
      sourceClient: '豆奶页',
      requestPreview: '{"model":"豆奶-Pro","max_tokens":8192,"messages":[…]}',
      replyPreview: '',
      forwardError: null,
    },
  ];

  const requestDetail: RequestDetail = {
    ...requests[0]!,
    inputTokens: 1284,
    outputTokens: 320,
    cacheReadTokens: 512,
    tokenSource: 'upstream',
    requestJson: requests[0]!.requestPreview,
    replyContent: '好的，我按三块来整理：\n\n## 完成事项\n- 把操作台的用量统计接入了模型单价',
    forwardErrorAt: null,
    billingModel: 'deepseek-chat',
  };

  const daily: UsageResponse['daily'] = [];
  for (let i = 6; i >= 0; i -= 1) {
    const day = new Date(now - i * 86_400_000);
    const key = `${day.getFullYear()}-${String(day.getMonth() + 1).padStart(2, '0')}-${String(day.getDate()).padStart(2, '0')}`;
    daily.push({
      day: key,
      requests: 3 + ((i * 5) % 9),
      input_tokens: 8200 + i * 1400,
      output_tokens: 2100 + i * 420,
      cache_read_tokens: 3400 + i * 900,
    });
  }

  const usage: UsageResponse = {
    totals: {
      requests: 42,
      inputTokens: 128_400,
      outputTokens: 31_200,
      cacheReadTokens: 51_200,
      cacheHitRate: 0.37,
      costs: { CNY: 3.42, unpricedRequests: 2 },
    },
    daily,
    byModel: [
      { name: '豆奶-Pro', requests: 31, inputTokens: 98_400, outputTokens: 24_600, cacheReadTokens: 41_200, inputCost: 1.2, outputCost: 0.8, cacheReadCost: 0.2, currency: 'CNY' },
      { name: '豆奶-Lite', requests: 11, inputTokens: 30_000, outputTokens: 6_600, cacheReadTokens: 10_000, inputCost: 0.2, outputCost: 0.1, cacheReadCost: 0.02, currency: 'CNY' },
    ],
    byProvider: [
      { name: '豆奶-Pro', requests: 31, inputTokens: 98_400, outputTokens: 24_600, cacheReadTokens: 41_200 },
      { name: '豆奶-Lite', requests: 11, inputTokens: 30_000, outputTokens: 6_600, cacheReadTokens: 10_000 },
    ],
    bySource: [
      { name: 'Claude Code', requests: 18, inputTokens: 52_000, outputTokens: 12_000, cacheReadTokens: 22_000 },
      { name: 'Cherry Studio', requests: 12, inputTokens: 40_000, outputTokens: 9_600, cacheReadTokens: 16_000 },
      { name: '豆奶页', requests: 8, inputTokens: 22_400, outputTokens: 6_000, cacheReadTokens: 8_200 },
      { name: 'ChatBox', requests: 4, inputTokens: 14_000, outputTokens: 3_600, cacheReadTokens: 5_000 },
    ],
    from: now - 7 * 86_400_000,
    to: now,
  };

  const prices: ModelPrice[] = [
    { id: 'price-1', model: 'deepseek-chat', inputPerM: 2, outputPerM: 8, cacheReadPerM: 0.5, currency: 'CNY', createdAt: now, updatedAt: now },
    { id: 'price-2', model: 'qwen-plus', inputPerM: 0.8, outputPerM: 2, cacheReadPerM: 0.2, currency: 'CNY', createdAt: now, updatedAt: now },
  ];

  const settings: SettingsInfo = {
    defaultTimeoutMs: 120_000,
    defaultProviderId: 'p1',
    pageRateLimit: 10,
    callerKey: 'sk-dounai-demo-0000000000000000',
    sensitiveWords: '',
    sensitiveFilterEnabled: true,
    memoryEnabled: true,
    providerProtocol: 'anthropic',
    providerMaxTokens: 8192,
  };

  const providers: ProviderInfo[] = [
    {
      id: 'p1',
      name: '豆奶-Pro',
      displayName: '豆奶 Pro',
      baseUrl: 'https://api.deepseek.com/anthropic',
      model: 'deepseek-chat',
      pageVisible: true,
      hasApiKey: true,
      apiKeyMasked: 'sk-****7a2f',
      createdAt: now - 86_400_000 * 30,
      updatedAt: now - 86_400_000 * 2,
    },
    {
      id: 'p2',
      name: '豆奶-Lite',
      displayName: '豆奶 Lite',
      baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
      model: 'qwen-plus',
      pageVisible: false,
      hasApiKey: true,
      apiKeyMasked: 'sk-****19c4',
      createdAt: now - 86_400_000 * 14,
      updatedAt: now - 86_400_000 * 5,
    },
  ];

  const threadList = [...threads];
  const requestList = [...requests];
  const providerList = [...providers];
  const priceList = [...prices];
  const settingsState = { ...settings };

  const realFetch = window.fetch.bind(window);
  window.fetch = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
    if (!url.includes('/admin/api/')) return realFetch(input, init);
    const method = init?.method ?? 'GET';
    const body = bodyOf(init);

    const blacklist = url.match(/\/admin\/api\/threads\/([^/?]+)\/blacklist/);
    if (blacklist) {
      const id = decodeURIComponent(blacklist[1] ?? '');
      const thread = threadList.find((item) => item.id === id);
      const next = body.blacklisted === true;
      if (thread) thread.blacklisted = next;
      return json({ ok: true, blacklisted: next });
    }

    if (method === 'DELETE' && url.endsWith('/admin/api/threads')) {
      const ids = Array.isArray(body.ids) ? body.ids.filter((item): item is string => typeof item === 'string') : [];
      for (const id of ids) {
        const index = threadList.findIndex((item) => item.id === id);
        if (index >= 0) threadList.splice(index, 1);
        for (let i = requestList.length - 1; i >= 0; i -= 1) {
          if (requestList[i]?.threadId === id) requestList.splice(i, 1);
        }
      }
      return json({ ok: true, deleted: ids.length, failedJobs: 0 });
    }

    const threadId = url.match(/\/admin\/api\/threads\/([^/?]+)$/);
    if (threadId) {
      const id = decodeURIComponent(threadId[1] ?? '');
      if (method === 'DELETE') {
        const index = threadList.findIndex((item) => item.id === id);
        if (index >= 0) threadList.splice(index, 1);
        for (let i = requestList.length - 1; i >= 0; i -= 1) {
          if (requestList[i]?.threadId === id) requestList.splice(i, 1);
        }
        return json({ ok: true, failedJobs: 0 });
      }
      const thread = threadList.find((item) => item.id === id);
      return json({
        ...detail,
        thread: { ...detail.thread, id, title: thread?.title ?? '演示会话' },
      });
    }

    if (url.endsWith('/admin/api/threads')) return json({ threads: threadList, ok: true });
    if (url.includes('/admin/api/requests?')) {
      return json({ total: requestList.length, limit: 50, offset: 0, requests: requestList });
    }
    if (/\/admin\/api\/requests\/[^?]+/.test(url)) return json(requestDetail);
    if (url.includes('/admin/api/usage')) return json(usage);

    const priceId = url.match(/\/admin\/api\/model-prices\/([^/?]+)$/);
    if (priceId) {
      const id = decodeURIComponent(priceId[1] ?? '');
      const index = priceList.findIndex((item) => item.id === id);
      if (method === 'DELETE') {
        if (index >= 0) priceList.splice(index, 1);
        return json({ ok: true });
      }
      if (index >= 0) {
        const price = priceList[index]!;
        price.model = typeof body.model === 'string' ? body.model : price.model;
        price.inputPerM = Number(body.inputPerM ?? price.inputPerM);
        price.outputPerM = Number(body.outputPerM ?? price.outputPerM);
        price.cacheReadPerM = Number(body.cacheReadPerM ?? price.cacheReadPerM);
        price.currency = body.currency === 'USD' ? 'USD' : 'CNY';
        price.updatedAt = Date.now();
        return json({ price });
      }
      return json({ ok: true });
    }
    if (url.endsWith('/admin/api/model-prices')) {
      if (method === 'POST') {
        const price: ModelPrice = {
          id: `price-${Date.now().toString(36)}`,
          model: typeof body.model === 'string' ? body.model : '',
          inputPerM: Number(body.inputPerM ?? 0),
          outputPerM: Number(body.outputPerM ?? 0),
          cacheReadPerM: Number(body.cacheReadPerM ?? 0),
          currency: body.currency === 'USD' ? 'USD' : 'CNY',
          createdAt: Date.now(),
          updatedAt: Date.now(),
        };
        priceList.push(price);
        return json({ price });
      }
      return json({ prices: priceList });
    }

    if (url.includes('/admin/api/caller-key')) {
      settingsState.callerKey = `sk-dounai-demo-${Date.now().toString(36)}`;
      return json({ callerKey: settingsState.callerKey });
    }

    if (/\/admin\/api\/providers\/[^/]+\/test/.test(url)) {
      return json({ ok: true, latencyMs: 186, preview: '豆奶也在这里。' });
    }
    const providerId = url.match(/\/admin\/api\/providers\/([^/?]+)$/);
    if (providerId) {
      const id = decodeURIComponent(providerId[1] ?? '');
      const index = providerList.findIndex((item) => item.id === id);
      if (method === 'DELETE') {
        if (index >= 0) providerList.splice(index, 1);
        return json({ ok: true });
      }
      if (index >= 0) {
        const provider = providerList[index]!;
        provider.name = typeof body.name === 'string' ? body.name : provider.name;
        provider.displayName = typeof body.displayName === 'string' ? body.displayName : provider.displayName;
        provider.baseUrl = typeof body.baseUrl === 'string' ? body.baseUrl : provider.baseUrl;
        provider.model = typeof body.model === 'string' ? body.model : provider.model;
        provider.pageVisible = body.pageVisible === true;
        if (typeof body.apiKey === 'string' && body.apiKey !== '') {
          provider.hasApiKey = true;
          provider.apiKeyMasked = 'sk-****demo';
        }
        provider.updatedAt = Date.now();
        return json({ provider });
      }
      return json({ ok: true });
    }
    if (url.endsWith('/admin/api/providers')) {
      if (method === 'POST') {
        const provider: ProviderInfo = {
          id: `p-${Date.now().toString(36)}`,
          name: typeof body.name === 'string' ? body.name : '',
          displayName: typeof body.displayName === 'string' ? body.displayName : '',
          baseUrl: typeof body.baseUrl === 'string' ? body.baseUrl : '',
          model: typeof body.model === 'string' ? body.model : '',
          pageVisible: body.pageVisible === true,
          hasApiKey: typeof body.apiKey === 'string' && body.apiKey !== '',
          apiKeyMasked: typeof body.apiKey === 'string' && body.apiKey !== '' ? 'sk-****demo' : '',
          createdAt: Date.now(),
          updatedAt: Date.now(),
        };
        providerList.push(provider);
        return json({ provider });
      }
      return json({ providers: providerList });
    }

    if (url.includes('/admin/api/settings')) {
      if (method === 'PATCH') {
        const target = settingsState as unknown as Record<string, unknown>;
        for (const [key, value] of Object.entries(body)) {
          if (key !== 'adminPassword' && key !== 'currentPassword') target[key] = value;
        }
      }
      return json({ ...settingsState, ok: true });
    }

    return json({ ok: true });
  };

  state.booting = false;
  state.authed = true;
  state.loginError = '';
  state.threads = threadList;
  state.settings = settingsState;
  state.providers = providerList;
  if (location.hash === '' || location.hash.startsWith('#/threads')) {
    state.selectedId = 'demo-1';
    state.detail = detail;
    if (location.hash === '') history.replaceState(null, '', '#/threads/demo-1');
  }
}

function json(data: unknown): Response {
  return new Response(JSON.stringify(data), {
    status: 200,
    headers: { 'content-type': 'application/json' },
  });
}

function bodyOf(init: RequestInit | undefined): Record<string, unknown> {
  if (typeof init?.body !== 'string') return {};
  try {
    return JSON.parse(init.body) as Record<string, unknown>;
  } catch {
    return {};
  }
}
