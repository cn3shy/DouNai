export type Role = 'user' | 'assistant';

/** 图片附件：Blob 存 IndexedDB，dataUrl 只在发送时按需生成。 */
export interface ImageAttachment {
  id: string;
  blob: Blob;
  /** 缩略 / 展示用的 object URL，加载后生成。 */
  url?: string;
}

export interface ChatMessage {
  role: Role;
  content: string;
  reasoning?: string;
  error?: boolean;
  errorMsg?: string;
  /** 用户消息携带的图片。 */
  images?: ImageAttachment[];
  /** 用户消息上的重试计数，用于限制每条消息最多重试 MAX_RETRIES 次。 */
  retries?: number;
}

export interface Conversation {
  id: string;
  title: string;
  createdAt: number;
  messages: ChatMessage[];
}

/** 发给 /api/chat 的消息 content：纯文本或 OpenAI vision 部件数组。 */
export type PayloadContent = string | Array<
  { type: 'text'; text: string }
  | { type: 'image_url'; image_url: { url: string } }
>;

export interface PayloadMessage {
  role: Role | 'system';
  content: PayloadContent;
}
