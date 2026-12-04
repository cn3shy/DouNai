import type { PayloadMessage } from './types';

export interface StreamHandlers {
  onDelta(content: string, reasoning: string): void;
}

export type StreamResult = 'ok' | 'blocked';

/** 服务端在 SSE 流里明确给出的失败原因（上游失败等），区别于网络层错误。 */
export class StreamError extends Error {}

/** 同源 /api/chat；服务端负责选厂商与注入 Key，这里带上访客选的模型别名。 */
export async function streamChat(
  messages: PayloadMessage[],
  model: string,
  handlers: StreamHandlers,
  signal: AbortSignal,
): Promise<StreamResult> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(model === '' ? { messages } : { messages, model }),
    signal,
  });

  // 服务端敏感词拦截：静默丢弃本轮回复
  if (response.headers.get('X-Dounai-Blocked') === '1') {
    try {
      await response.body?.cancel();
    } catch {
      /* 忽略取消流的异常 */
    }
    return 'blocked';
  }

  if (!response.ok || response.body === null) {
    let message = `请求失败(${response.status})`;
    try {
      const body = (await response.json()) as { error?: { message?: string } };
      message = body.error?.message || message;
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

  for (;;) {
    const { done, value } = await reader.read();
    if (done) break;
    buffer += decoder.decode(value, { stream: true });

    let newline: number;
    while ((newline = buffer.indexOf('\n')) >= 0) {
      const line = buffer.slice(0, newline).trim();
      buffer = buffer.slice(newline + 1);
      if (!line.startsWith('data:')) continue;
      const payload = line.slice(5).trim();
      if (payload === '' || payload === '[DONE]') continue;

      let data: {
        choices?: Array<{ delta?: Record<string, unknown>; message?: Record<string, unknown> }>;
        error?: { message?: string };
      };
      try {
        data = JSON.parse(payload) as typeof data;
      } catch {
        continue;
      }
      // 网关在流里回的错误帧（超时 / 自动转发失败）：带着服务端原因直接抛出
      const serverError = data.error?.message;
      if (typeof serverError === 'string' && serverError !== '') {
        throw new StreamError(serverError);
      }
      const choice = data.choices?.[0];
      const delta = choice?.delta ?? choice?.message ?? {};
      const reason = (delta.reasoning_content ?? delta.reasoning) as string | undefined;
      const text = delta.content as string | undefined;
      if (typeof reason === 'string' && reason !== '') {
        reasoning += reason;
        handlers.onDelta(content, reasoning);
      }
      if (typeof text === 'string' && text !== '') {
        content += text;
        handlers.onDelta(content, reasoning);
      }
    }
  }
  return 'ok';
}

export interface ModelOption {
  alias: string;
  label: string;
}

/** 豆奶页可选模型列表；空数组 = 后端没配厂商，隐藏选择器。 */
export async function fetchModels(): Promise<ModelOption[]> {
  try {
    const response = await fetch('/api/config');
    if (!response.ok) return [];
    const body = (await response.json()) as { models?: unknown };
    if (!Array.isArray(body.models)) return [];
    const models: ModelOption[] = [];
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
    return models;
  } catch {
    return [];
  }
}
