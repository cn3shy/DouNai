package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.TestDb;

class MemoryStoreTest {

    @Test
    void saveProfileTruncateAndClear() throws Exception {
        try (TestDb db = new TestDb()) {
            MemoryStore store = new MemoryStore(db.jdbc());
            assertThat(store.profile("device-a")).isEmpty();

            store.save("device-a", "  用户叫小明，喜欢咖啡  ");
            assertThat(store.profile("device-a")).isEqualTo("用户叫小明，喜欢咖啡");
            assertThat(store.profile("device-b")).isEmpty();

            // 覆盖更新
            store.save("device-a", "用户叫小红");
            assertThat(store.profile("device-a")).isEqualTo("用户叫小红");

            // 超长截断
            store.save("device-a", "长".repeat(MemoryStore.MAX_PROFILE_CHARS + 500));
            assertThat(store.profile("device-a")).hasSize(MemoryStore.MAX_PROFILE_CHARS);

            store.clear("device-a");
            assertThat(store.profile("device-a")).isEmpty();
        }
    }
}
