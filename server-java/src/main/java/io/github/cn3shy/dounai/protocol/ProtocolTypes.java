package io.github.cn3shy.dounai.protocol;

import java.util.List;

public final class ProtocolTypes {
    public static final String OPENAI = "openai";
    public static final String ANTHROPIC = "anthropic";

    /** 图片在消息里的文本投影：存储、指纹、标题、去重都用它代替二进制。 */
    public static final String IMAGE_PLACEHOLDER = "[图片]";

    private ProtocolTypes() {
    }

    /** 消息内容部件：文本或内嵌图片。 */
    public sealed interface ContentPart permits TextPart, ImagePart {
    }

    public record TextPart(String text) implements ContentPart {
    }

    /**
     * 内嵌图片，base64 编码。只接受 png / jpeg / webp 的 data URI，不接受外链
     * （不让服务端或上游去拉任意 URL）。
     */
    public record ImagePart(String mimeType, String dataBase64) implements ContentPart {
        public static final List<String> ALLOWED_TYPES = List.of("image/png", "image/jpeg", "image/webp");

        public String dataUri() {
            return "data:" + mimeType + ";base64," + dataBase64;
        }

        public static boolean allowedType(String mimeType) {
            return mimeType != null && ALLOWED_TYPES.contains(mimeType.toLowerCase());
        }
    }

    /**
     * 内部统一消息模型。{@code content} 永远是文本投影（纯文本消息就是原文）；
     * {@code parts} 只在带图片时非 null，按原始顺序保留文本与图片。
     */
    public record ChatMessage(String role, String content, List<ContentPart> parts) {
        public ChatMessage(String role, String content) {
            this(role, content, null);
        }

        public boolean hasImages() {
            return imageCount() > 0;
        }

        public int imageCount() {
            if (parts == null) return 0;
            int n = 0;
            for (ContentPart part : parts) {
                if (part instanceof ImagePart) n++;
            }
            return n;
        }

        /** 去掉图片、换成占位文本的副本（控制发给模型的图片数量）。 */
        public ChatMessage withoutImages() {
            if (!hasImages()) return this;
            StringBuilder sb = new StringBuilder();
            for (ContentPart part : parts) {
                if (part instanceof TextPart text) sb.append(text.text());
                else sb.append(IMAGE_PLACEHOLDER);
            }
            return new ChatMessage(role, sb.toString());
        }
    }

    /** 内部统一模型：协议适配层负责"协议形状 ↔ 此模型"的翻译。 */
    public record Prompt(String model, String system, List<ChatMessage> messages, Integer maxTokens) {
        public Prompt(String model, String system, List<ChatMessage> messages) {
            this(model, system, messages, null);
        }
    }

    public record ParseResult<T>(boolean ok, T value, String message) {
        public static <T> ParseResult<T> ok(T value) {
            return new ParseResult<>(true, value, null);
        }

        public static <T> ParseResult<T> fail(String message) {
            return new ParseResult<>(false, null, message);
        }
    }

    /** 粗略估算 token 数：CJK 1 字 ≈ 1 token，其余 4 字符 ≈ 1 token。 */
    public static int estimateTokens(String text) {
        if (text == null || text.isEmpty()) return 0;
        int cjk = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (isCjk(cp)) cjk++;
            i += Character.charCount(cp);
        }
        return cjk + (int) Math.ceil((text.length() - cjk) / 4.0);
    }

    private static boolean isCjk(int cp) {
        return (cp >= 0x3000 && cp <= 0x303F)
                || (cp >= 0x3040 && cp <= 0x30FF)
                || (cp >= 0x3400 && cp <= 0x4DBF)
                || (cp >= 0x4E00 && cp <= 0x9FFF)
                || (cp >= 0xF900 && cp <= 0xFAFF)
                || (cp >= 0xFF00 && cp <= 0xFFEF);
    }
}
