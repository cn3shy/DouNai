package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.TestDb;
import io.github.cn3shy.dounai.core.ConversationStore.ImportConversation;
import io.github.cn3shy.dounai.core.ConversationStore.ImportMessage;

class ConversationStoreTest {

    @Test
    void createListAppendAndDelete() throws Exception {
        try (TestDb db = new TestDb()) {
            ConversationStore store = new ConversationStore(db.jdbc());
            var conversation = store.create("device-a", "你好世界", "豆奶-Pro");
            assertThat(store.list("device-a")).hasSize(1);
            assertThat(store.list("device-b")).isEmpty();

            store.append(conversation.id(), "user", "你好", "", List.of());
            store.append(conversation.id(), "assistant", "你好呀", "先想一想", List.of());

            var messages = store.messages(conversation.id());
            assertThat(messages).extracting(ConversationStore.Message::role)
                    .containsExactly("user", "assistant");
            assertThat(messages.get(1).reasoning()).isEqualTo("先想一想");
            assertThat(store.list("device-a").get(0).lastMessage()).isEqualTo("你好呀");

            // 别的设备不能删、不能读
            assertThat(store.get("device-b", conversation.id())).isNull();
            assertThat(store.delete("device-b", conversation.id())).isFalse();

            assertThat(store.delete("device-a", conversation.id())).isTrue();
            assertThat(store.messages(conversation.id())).isEmpty();
        }
    }

    @Test
    void imagesRoundTripAndWindowFields() throws Exception {
        try (TestDb db = new TestDb()) {
            ConversationStore store = new ConversationStore(db.jdbc());
            var conversation = store.create("device-a", "图片", "");
            String png = "data:image/png;base64,iVBORw0KGgo=";
            store.append(conversation.id(), "user", "看图", "", List.of(png));
            assertThat(store.messages(conversation.id()).get(0).images()).containsExactly(png);
        }
    }

    @Test
    void deleteTrailingAssistantKeepsLastUserTurn() throws Exception {
        try (TestDb db = new TestDb()) {
            ConversationStore store = new ConversationStore(db.jdbc());
            var conversation = store.create("device-a", "t", "");
            store.append(conversation.id(), "user", "u1", "", List.of());
            store.append(conversation.id(), "assistant", "a1", "", List.of());
            store.append(conversation.id(), "user", "u2", "", List.of());
            store.append(conversation.id(), "assistant", "a2-1", "", List.of());
            store.append(conversation.id(), "assistant", "a2-2", "", List.of());

            store.deleteTrailingAssistant(conversation.id());

            assertThat(store.messages(conversation.id()))
                    .extracting(ConversationStore.Message::content)
                    .containsExactly("u1", "a1", "u2");
        }
    }

    @Test
    void importCreatesConversationsWithTitles() throws Exception {
        try (TestDb db = new TestDb()) {
            ConversationStore store = new ConversationStore(db.jdbc());
            int imported = store.importAll("device-a", List.of(
                    new ImportConversation("", "豆奶-Pro", 1L, List.of(
                            new ImportMessage("user", "旧消息", List.of()),
                            new ImportMessage("assistant", "旧回复", List.of()))),
                    new ImportConversation("", "", null, List.of())));
            assertThat(imported).isEqualTo(1);
            var list = store.list("device-a");
            assertThat(list).hasSize(1);
            assertThat(list.get(0).conversation().title()).isEqualTo("旧消息");
            assertThat(store.messages(list.get(0).conversation().id())).hasSize(2);
        }
    }

    @Test
    void titleOfNormalizesWhitespaceAndTruncates() {
        assertThat(ConversationStore.titleOf("  你  好  ")).isEqualTo("你 好");
        assertThat(ConversationStore.titleOf("")).isEqualTo("[图片]");
        assertThat(ConversationStore.titleOf("一".repeat(30))).hasSize(20);
    }
}
