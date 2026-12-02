import type { ImageAttachment } from './types';

/** 每条消息最多携带的图片数（与后端 DounaiController.MAX_IMAGES_PER_MESSAGE 一致）。 */
export const MAX_IMAGES_PER_MESSAGE = 3;

/** 压缩目标：长边不超过这个像素（约等于主流视觉模型的输入上限）。 */
const MAX_EDGE = 1568;

const ACCEPTED = ['image/png', 'image/jpeg', 'image/webp'];

function uid(): string {
  return Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
}

export function isAcceptedImage(file: File): boolean {
  return ACCEPTED.includes(file.type);
}

/** 压缩并转成 JPEG Blob：长边 ≤ 1568px。canvas.toBlob 失败时返回 null。 */
async function compress(file: File): Promise<Blob | null> {
  const bitmap = await createImageBitmap(file);
  try {
    const scale = Math.min(1, MAX_EDGE / Math.max(bitmap.width, bitmap.height));
    const width = Math.max(1, Math.round(bitmap.width * scale));
    const height = Math.max(1, Math.round(bitmap.height * scale));
    const canvas = document.createElement('canvas');
    canvas.width = width;
    canvas.height = height;
    const context = canvas.getContext('2d');
    if (context === null) return null;
    // JPEG 没有透明通道：先铺白底，避免 PNG 透明区域变黑
    context.fillStyle = '#ffffff';
    context.fillRect(0, 0, width, height);
    context.drawImage(bitmap, 0, 0, width, height);
    return await new Promise<Blob | null>((resolve) => {
      canvas.toBlob(resolve, 'image/jpeg', 0.85);
    });
  } finally {
    bitmap.close();
  }
}

/** 文件 → 压缩后的附件。不支持的类型抛异常（调用方负责提示）。 */
export async function fileToAttachment(file: File): Promise<ImageAttachment> {
  if (!isAcceptedImage(file)) {
    throw new Error('只支持 PNG / JPG / WebP 图片');
  }
  const blob = await compress(file);
  if (blob === null) throw new Error('图片处理失败，换一张试试');
  return { id: uid(), blob };
}

/** Blob → data URL（发送给后端时按需生成）。 */
export function blobToDataUrl(blob: Blob): Promise<string> {
  return new Promise((resolve, reject) => {
    const reader = new FileReader();
    reader.onload = () => { resolve(String(reader.result)); };
    reader.onerror = () => { reject(new Error('读取图片失败')); };
    reader.readAsDataURL(blob);
  });
}

/** 生成展示用 object URL（幂等）。 */
export function objectUrlOf(image: ImageAttachment): string {
  if (image.url === undefined) image.url = URL.createObjectURL(image.blob);
  return image.url;
}
