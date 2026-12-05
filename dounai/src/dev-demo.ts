/**
 * 仅开发环境：通过 /?demo 打开一套假数据 + 假 SSE，用于本地演示/视觉验收。
 * 生产构建不会走这个分支。
 */
import type { ConversationDetail, ConversationSummary, ServerMessage } from './api';

const now = Date.now();

const mainMessages: ServerMessage[] = [
  {
    role: 'user',
    content: '帮我写一份本周工作周报，内容包括完成事项、遇到的问题和下周计划',
    reasoning: '',
    images: [],
    createdAt: now - 3_600_000,
  },
  {
    role: 'assistant',
    content:
      '好的，我按三块来整理：\n\n## 完成事项\n- 把操作台的用量统计接入了模型单价\n- 修掉了 Anthropic 上游并行工具调用的合并问题\n\n## 遇到的问题\n- 请求监控里 5 秒轮询和展开详情会互相抢状态，暂时在展开时暂停轮询。\n\n## 下周计划\n- 把请求筛选的时间范围改成可保存的预设\n- 补一轮移动端走查',
    reasoning: '先确认用户要的是周报，不是日报；按完成事项、问题、下周计划三块组织，语气保持简洁。',
    images: [],
    createdAt: now - 3_590_000,
  },
  {
    role: 'user',
    content: '再帮我看看这段代码有什么问题：\n\n```ts\nconst count: number = "1";\nconsole.log(count + 1);\n```',
    reasoning: '',
    images: [],
    createdAt: now - 1_800_000,
  },
  {
    role: 'assistant',
    content:
      '这里把字符串 `"1"` 赋给了 `number`，TypeScript 会直接报类型错误。\n\n```ts\nconst count: number = 1;\nconsole.log(count + 1);\n```\n\n如果值来自输入，先用 `Number(...)` 转一次，再判断 `Number.isFinite`。',
    reasoning: '',
    images: [],
    createdAt: now - 1_790_000,
  },
];

const summaries: ConversationSummary[] = [
  {
    id: 'demo-chat',
    title: '帮我写一份本周工作周报',
    model: 'dounai-pro',
    createdAt: now - 3_600_000,
    updatedAt: now - 1_790_000,
    lastMessage: '这里把字符串 "1" 赋给了 number，TypeScript 会直接报类型错误。',
  },
  {
    id: 'demo-trip',
    title: '周末两天短途旅行',
    model: 'dounai-pro',
    createdAt: now - 86_400_000 * 2,
    updatedAt: now - 86_400_000,
    lastMessage: '预算 1000 以内可以走杭州—绍兴这条线。',
  },
  {
    id: 'demo-poem',
    title: '以秋天的傍晚为题写一首小诗',
    model: 'dounai-lite',
    createdAt: now - 86_400_000 * 4,
    updatedAt: now - 86_400_000 * 3,
    lastMessage: '风把影子拉长，像一封还没写完的信。',
  },
];

const details: Record<string, ConversationDetail> = {
  'demo-chat': {
    id: 'demo-chat',
    title: '帮我写一份本周工作周报',
    model: 'dounai-pro',
    createdAt: now - 3_600_000,
    updatedAt: now - 1_790_000,
    messages: mainMessages,
  },
  'demo-trip': {
    id: 'demo-trip',
    title: '周末两天短途旅行',
    model: 'dounai-pro',
    createdAt: now - 86_400_000 * 2,
    updatedAt: now - 86_400_000,
    messages: [
      {
        role: 'user',
        content: '帮我规划一个周末两天的短途旅行，轻松一点，预算 1000 元以内',
        reasoning: '',
        images: [],
        createdAt: now - 86_400_000,
      },
      {
        role: 'assistant',
        content:
          '预算 1000 以内可以走杭州—绍兴这条线：\n\n- 第一天：杭州西湖边散步，下午坐地铁到绍兴，住老城附近。\n- 第二天：鲁迅故里、仓桥直街，下午返程。\n\n住宿控制在 300 左右，其余留给交通和吃饭。',
        reasoning: '用户要轻松、两天的短途，预算 1000 内。优先考虑高铁可达、步行友好的城市。',
        images: [],
        createdAt: now - 86_399_000,
      },
    ],
  },
  'demo-poem': {
    id: 'demo-poem',
    title: '以秋天的傍晚为题写一首小诗',
    model: 'dounai-lite',
    createdAt: now - 86_400_000 * 4,
    updatedAt: now - 86_400_000 * 3,
    messages: [
      {
        role: 'user',
        content: '以「秋天的傍晚」为题写一首小诗',
        reasoning: '',
        images: [],
        createdAt: now - 86_400_000 * 3,
      },
      {
        role: 'assistant',
        content:
          '风把影子拉长，\n像一封还没写完的信。\n街角的银杏先黄了，\n替我们记住这一年。',
        reasoning: '',
        images: [],
        createdAt: now - 86_400_000 * 3 + 1000,
      },
    ],
  },
};

function json(data: unknown): Response {
  return new Response(JSON.stringify(data), {
    status: 200,
    headers: { 'content-type': 'application/json' },
  });
}

function detailFor(id: string): ConversationDetail {
  return details[id] ?? {
    ...details['demo-chat']!,
    id,
    title: '本地演示会话',
  };
}

function chatReply(body: Record<string, unknown>): Response {
  const content = typeof body.content === 'string' ? body.content.trim() : '';
  const reply = content === ''
    ? '这是本地 mock 演示。你可以继续输入，我会用一段假流式回复你。'
    : `收到。这是本地演示，不会真的请求线上模型。你刚才说的是：「${content.slice(0, 60)}${content.length > 60 ? '…' : ''}」\n\n可以继续试停止、重新生成、复制和滚动。`;
  const conversationId = typeof body.conversationId === 'string' && body.conversationId !== ''
    ? body.conversationId
    : `demo-${Date.now().toString(36)}`;
  const reasoning = '先判断这个问题需不需要联网：像这种时效性问题，先搜索再回答会更稳。';
  const reasoningChunks = reasoning.match(/.{1,4}/gs) ?? [reasoning];
  const textChunks = reply.match(/.{1,6}/gs) ?? [reply];
  const events: Array<Record<string, unknown>> = [
    { type: 'content_block_start', index: 0, content_block: { type: 'thinking', thinking: '' } },
    ...reasoningChunks.map((text) => ({
      type: 'content_block_delta',
      index: 0,
      delta: { type: 'thinking_delta', thinking: text },
    })),
    { type: 'content_block_stop', index: 0 },
    { type: 'content_block_start', index: 1, content_block: { type: 'text', text: '' } },
    ...textChunks.map((text) => ({
      type: 'content_block_delta',
      index: 1,
      delta: { type: 'text_delta', text },
    })),
    { type: 'message_stop' },
  ];
  const encoder = new TextEncoder();
  let timer: ReturnType<typeof setInterval> | null = null;

  const stream = new ReadableStream<Uint8Array>({
    start(controller) {
      let index = 0;
      timer = setInterval(() => {
        if (index >= events.length) {
          controller.close();
          if (timer !== null) clearInterval(timer);
          return;
        }
        const event = events[index];
        index += 1;
        controller.enqueue(encoder.encode(`data: ${JSON.stringify(event)}\n\n`));
      }, 45);
    },
    cancel() {
      if (timer !== null) clearInterval(timer);
    },
  });

  return new Response(stream, {
    status: 200,
    headers: {
      'content-type': 'text/event-stream',
      'X-Dounai-Conversation': conversationId,
    },
  });
}

export function installChatDemo(): void {
  const realFetch = window.fetch.bind(window);
  window.fetch = async (input: RequestInfo | URL, init?: RequestInit): Promise<Response> => {
    const url = typeof input === 'string' ? input : input instanceof URL ? input.href : input.url;
    if (!url.includes('/api/')) return realFetch(input, init);
    const method = init?.method ?? 'GET';

    if (url.includes('/api/config')) return json({ models: [{ alias: 'dounai-pro', label: '豆奶 Pro' }, { alias: 'dounai-lite', label: '豆奶 Lite' }], webSearch: true });
    if (url.includes('/api/conversations/import')) return json({ imported: 0 });
    if (url.endsWith('/api/conversations')) return json({ conversations: summaries });
    if (/\/api\/conversations\/[^/]+$/.test(url) && method === 'DELETE') return json({ ok: true });
    if (/\/api\/conversations\/[^/]+$/.test(url)) {
      const id = decodeURIComponent(url.split('/').pop() ?? 'demo-chat');
      return json(detailFor(id));
    }
    if (url.endsWith('/api/chat')) {
      let body: Record<string, unknown> = {};
      if (typeof init?.body === 'string') {
        try { body = JSON.parse(init.body) as Record<string, unknown>; } catch { /* ignore */ }
      }
      return chatReply(body);
    }
    return json({});
  };
}
