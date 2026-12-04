export type Role = 'user' | 'assistant';

/** 待发送的图片：压缩后的 data URI。 */
export interface PendingImage {
  id: string;
  dataUrl: string;
}

export interface ChatMessage {
  role: Role;
  content: string;
  reasoning?: string;
  error?: boolean;
  errorMsg?: string;
  /** 用户消息携带的图片（data URI）。 */
  images?: string[];
  /** 用户消息上的重试计数，用于限制每条消息最多重试 MAX_RETRIES 次。 */
  retries?: number;
}

/** 豆奶页会话（服务端存储；messages 按需加载）。 */
export interface Conversation {
  id: string;
  title: string;
  model: string;
  createdAt: number;
  updatedAt: number;
  lastMessage?: string;
  messages: ChatMessage[];
  /** 详情是否已从服务端拉取过；新会话为 true。 */
  loaded: boolean;
}
