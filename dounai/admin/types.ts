export type Protocol = 'openai' | 'anthropic' | 'console';

/** 操作台四个顶层视图；hash 路由与门头栏共用。 */
export type AdminView = 'threads' | 'requests' | 'usage' | 'settings';

/** 请求来源（取代了旧的多 Key 体系里的 keyName） */
export interface ThreadSource {
  /** UA 识别出的客户端名，如「Claude Code」「Cherry Studio」 */
  sourceClient: string;
  sourceIp: string;
  /** 原始 User-Agent，详情里展示 */
  sourceUa: string;
}

export interface ThreadSummary extends ThreadSource {
  id: string;
  title: string;
  protocol: Protocol;
  model: string;
  createdAt: number;
  updatedAt: number;
  lastMessage: string;
  /** 已拉黑：网关入口直接拒绝该会话的新请求 */
  blacklisted: boolean;
  /** 豆奶页（匿名设备指纹）或 /v1 网关。 */
  origin: 'page' | 'gateway';
}

export interface Message {
  id: string;
  role: 'user' | 'assistant' | 'system';
  content: string;
  source: 'api' | 'console';
  jobId: string | null;
  createdAt: number;
  delivered: boolean;
  /** AI 回复的厂商名（别名）快照。只有 assistant 消息会带这个值。 */
  via: string;
  /** 用户消息附带的图片（data URI，来自请求快照；仅 OpenAI 协议请求会有）。 */
  images: string[];
}

/** 管理端可见的厂商配置（不含完整 Key）。name 即对外公开别名。 */
export interface ProviderInfo {
  id: string;
  name: string;
  /** 前端展示名；留空时页面回落到 name。 */
  displayName: string;
  baseUrl: string;
  model: string;
  pageVisible: boolean;
  hasApiKey: boolean;
  apiKeyMasked: string;
  createdAt: number;
  updatedAt: number;
}

export interface ProviderInput {
  name: string;
  displayName: string;
  baseUrl: string;
  apiKey: string;
  model: string;
  pageVisible?: boolean;
}

/** 会话内的一次请求（时间线用；完整请求体按需走请求详情接口）。 */
export interface ThreadRequest {
  id: string;
  status: string;
  model: string;
  via: string;
  providerName: string;
  createdAt: number;
  inputTokens: number | null;
  outputTokens: number | null;
  cacheReadTokens: number | null;
  forwardError: string | null;
  requestPreview: string;
}

export interface ThreadDetail {
  thread: ThreadSource & {
    id: string;
    title: string;
    protocol: Protocol;
    model: string;
    createdAt: number;
    updatedAt: number;
    blacklisted: boolean;
  };
  messages: Message[];
  requests: ThreadRequest[];
}

export interface SettingsInfo {
  defaultTimeoutMs: number;
  /** 默认厂商 id（别名路由的回落目标）；空串 = 未设置 */
  defaultProviderId: string;
  /** 豆奶页每 IP 每分钟消息上限；0 = 不限 */
  pageRateLimit: number;
  /** 全局唯一的调用方 Key，所有调用方共用 */
  callerKey: string;
  /** 敏感词原文（每行一个）；空串 = 使用后端内置词库 */
  sensitiveWords: string;
  /** 敏感词过滤开关；仅作用于豆奶公开入口 */
  sensitiveFilterEnabled: boolean;
  /** 长期记忆开关（豆奶页每轮回复后异步提取用户画像） */
  memoryEnabled: boolean;
  /** 上游协议；Anthropic Messages / OpenAI 兼容 */
  providerProtocol: 'anthropic' | 'openai';
  /** 未指定 max_tokens 时的上游输出上限（1–32768） */
  providerMaxTokens: number;
}

/** 请求监控列表项（不含完整请求体，完整内容走详情接口） */
export interface RequestRecord {
  id: string;
  threadId: string;
  threadTitle: string;
  protocol: Protocol;
  mode: string;
  status: string;
  model: string;
  createdAt: number;
  repliedAt: number | null;
  via: string;
  providerName: string;
  sourceIp: string;
  sourceUa: string;
  sourceClient: string;
  requestPreview: string;
  replyPreview: string;
  forwardError: string | null;
}

/** 请求详情：包含完整请求 JSON 与回复内容 */
export interface RequestDetail extends RequestRecord, TokenUsage {
  requestJson: string;
  replyContent: string | null;
  forwardErrorAt: number | null;
  /** 计费模型（转发时 = 厂商配置的模型；人工回复 = 线程模型） */
  billingModel: string;
}

export interface RequestPage {
  total: number;
  limit: number;
  offset: number;
  requests: RequestRecord[];
}

/** 请求详情里的 token 用量（v3 之前的旧记录为 null） */
export interface TokenUsage {
  inputTokens: number | null;
  outputTokens: number | null;
  cacheReadTokens: number | null;
  tokenSource: 'upstream' | 'estimated' | null;
}

/** 模型单价（每百万 token） */
export interface ModelPrice {
  id: string;
  model: string;
  inputPerM: number;
  outputPerM: number;
  cacheReadPerM: number;
  currency: 'CNY' | 'USD';
  createdAt: number;
  updatedAt: number;
}

export interface ModelPriceInput {
  model: string;
  inputPerM: number;
  outputPerM: number;
  cacheReadPerM: number;
  currency: 'CNY' | 'USD';
}

/** 用量分组行（模型/厂商/来源共用形状） */
export interface UsageGroup {
  name: string;
  requests: number;
  inputTokens: number;
  outputTokens: number;
  cacheReadTokens: number;
  /** 配了单价才有以下字段 */
  inputCost?: number;
  outputCost?: number;
  cacheReadCost?: number;
  currency?: 'CNY' | 'USD';
}

export interface UsageDaily {
  day: string;
  requests: number;
  input_tokens: number;
  output_tokens: number;
  cache_read_tokens: number;
}

export interface UsageResponse {
  totals: {
    requests: number;
    inputTokens: number;
    outputTokens: number;
    cacheReadTokens: number;
    cacheHitRate: number;
    costs: Record<string, number | string> & { unpricedRequests: number };
  };
  daily: UsageDaily[];
  byModel: UsageGroup[];
  byProvider: UsageGroup[];
  bySource: UsageGroup[];
  from: number;
  to: number;
}
