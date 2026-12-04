package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.MockUpstream;
import io.github.cn3shy.dounai.TestDb;
import io.github.cn3shy.dounai.core.ProviderStore.ProviderInput;
import io.github.cn3shy.dounai.protocol.ProtocolTypes.ChatMessage;

class MemoryUpdaterTest {

    @Test
    void updatesProfileWithMergedText() throws Exception {
        try (TestDb db = new TestDb(); MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200,
                    "{\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
                            + "\"content\":\"用户叫小明，喜欢咖啡\"}}]}"));
            ProviderStore providers = new ProviderStore(db.jdbc());
            var provider = providers.createProvider(new ProviderInput(
                    "测试厂商", upstream.base() + "/v1", "upstream-key", "upstream-model", true));
            MemoryStore store = new MemoryStore(db.jdbc());
            MemoryUpdater updater = new MemoryUpdater(new ProviderClient(), store);
            try {
                String result = updater.update(provider, "device-a", "用户叫小明", List.of(
                        new ChatMessage("user", "我叫小明，喜欢咖啡"),
                        new ChatMessage("assistant", "记住啦")));

                assertThat(result).isEqualTo("用户叫小明，喜欢咖啡");
                assertThat(store.profile("device-a")).isEqualTo("用户叫小明，喜欢咖啡");

                var sent = io.github.cn3shy.dounai.core.Json.parse(upstream.requests().get(0).body());
                assertThat(sent.path("stream").asBoolean()).isFalse();
                assertThat(sent.path("max_tokens").asInt()).isEqualTo(MemoryUpdater.MAX_TOKENS);
                String system = sent.path("messages").get(0).path("content").asText();
                assertThat(system).contains("记忆整理器");
                String user = sent.path("messages").get(1).path("content").asText();
                assertThat(user).contains("用户叫小明").contains("我叫小明").contains("喜欢咖啡");
                assertThat(sent.path("messages").get(0).path("role").asText()).isEqualTo("system");
            } finally {
                updater.shutdown();
            }
        }
    }

    @Test
    void blankTranscriptKeepsExistingProfile() throws Exception {
        try (TestDb db = new TestDb()) {
            MemoryStore store = new MemoryStore(db.jdbc());
            MemoryUpdater updater = new MemoryUpdater(new ProviderClient(), store);
            try {
                String result = updater.update(null, "device-a", "旧画像", List.of());
                assertThat(result).isEqualTo("旧画像");
            } finally {
                updater.shutdown();
            }
        }
    }

    @Test
    void transcriptKeepsOnlyRecentMessages() throws Exception {
        try (TestDb db = new TestDb(); MockUpstream upstream = new MockUpstream()) {
            upstream.setHandler((request, out) -> MockUpstream.writeJson(out, 200,
                    "{\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\",\"content\":\"新画像\"}}]}"));
            ProviderStore providers = new ProviderStore(db.jdbc());
            var provider = providers.createProvider(new ProviderInput(
                    "测试厂商", upstream.base() + "/v1", "upstream-key", "upstream-model", true));
            MemoryStore store = new MemoryStore(db.jdbc());
            MemoryUpdater updater = new MemoryUpdater(new ProviderClient(), store);
            try {
                List<ChatMessage> messages = new java.util.ArrayList<>();
                for (int i = 0; i < 20; i++) {
                    messages.add(new ChatMessage(i % 2 == 0 ? "user" : "assistant", "第" + i + "条"));
                }
                updater.update(provider, "device-a", "", messages);
                var sent = io.github.cn3shy.dounai.core.Json.parse(upstream.requests().get(0).body());
                String user = sent.path("messages").get(1).path("content").asText();
                assertThat(user).doesNotContain("第0条").doesNotContain("第11条").contains("第12条");
            } finally {
                updater.shutdown();
            }
        }
    }
}
