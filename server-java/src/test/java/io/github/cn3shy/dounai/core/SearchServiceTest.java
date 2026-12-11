package io.github.cn3shy.dounai.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import io.github.cn3shy.dounai.MockUpstream;
import io.github.cn3shy.dounai.config.DounaiProperties;

class SearchServiceTest {

    private static DounaiProperties properties(String searchBaseUrl) {
        return new DounaiProperties(
                null, null, 60_000, "dounai",
                15_000, 20_000, 1,
                new DounaiProperties.Page("豆奶", "", "", 0, searchBaseUrl),
                "Lax");
    }

    @Test
    void formatsResultsFromSearxng() throws Exception {
        try (MockUpstream search = new MockUpstream()) {
            search.setHandler((request, out) -> MockUpstream.writeJson(out, 200, io.github.cn3shy.dounai.core.Json.stringify(
                    Map.of("results", List.of(
                            Map.of("title", "标题一", "url", "https://a.example", "content", "摘要一"),
                            Map.of("title", "标题二", "url", "https://b.example", "content", "摘要二"))))));
            SearchService service = new SearchService(properties(search.base()));

            assertThat(service.available()).isTrue();
            String result = service.search("测试 查询");
            assertThat(result)
                    .contains("[1] 标题一")
                    .contains("https://a.example")
                    .contains("摘要一")
                    .contains("[2] 标题二")
                    .contains("https://b.example");

            assertThat(search.requests()).hasSize(1);
            String path = search.requests().get(0).path();
            assertThat(path).contains("/search").contains("q=").contains("format=json");
        }
    }

    @Test
    void returnsEmptyOnFailureOrNoResults() throws Exception {
        try (MockUpstream search = new MockUpstream()) {
            search.setHandler((request, out) -> MockUpstream.writeJson(out, 500, "{}"));
            assertThat(new SearchService(properties(search.base())).search("x")).isEmpty();
        }
        try (MockUpstream search = new MockUpstream()) {
            search.setHandler((request, out) ->
                    MockUpstream.writeJson(out, 200, "{\"results\":[]}"));
            assertThat(new SearchService(properties(search.base())).search("x")).isEmpty();
        }
        SearchService disabled = new SearchService(properties(""));
        assertThat(disabled.available()).isFalse();
        assertThat(disabled.search("x")).isEmpty();
    }
}
