package io.github.cn3shy.dounai.core;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;

import io.github.cn3shy.dounai.config.DounaiProperties;

/**
 * 联网搜索（自托管 SearXNG）：把搜索结果整理成一段紧凑的参考文本，
 * 作为工具结果回填给模型。未配置 SEARXNG_BASE_URL 时整个功能关闭。
 */
@Service
public class SearchService {
    private static final Logger log = LoggerFactory.getLogger(SearchService.class);
    private static final int MAX_RESULTS = 5;
    private static final int SNIPPET_LIMIT = 300;
    private static final int TOTAL_LIMIT = 3000;

    private final String baseUrl;
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public SearchService(DounaiProperties properties) {
        String url = properties == null || properties.page() == null
                ? "" : properties.page().searchBaseUrl();
        this.baseUrl = url == null ? "" : url.trim().replaceAll("/+$", "");
    }

    public boolean available() {
        return !baseUrl.isEmpty();
    }

    /** 搜索并格式化结果；失败返回空串（调用方决定怎么提示模型）。 */
    public String search(String query) {
        if (!available() || query == null || query.isBlank()) return "";
        String endpoint = baseUrl + "/search?q=" + URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
                + "&format=json&language=zh-CN";
        HttpRequest request = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(5))
                .header("accept", "application/json")
                .GET()
                .build();
        try {
            HttpResponse<String> response = http.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                log.warn("搜索服务返回 {}：{}", response.statusCode(), truncate(response.body(), 200));
                return "";
            }
            return format(Json.tryParse(response.body()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (Exception e) {
            log.warn("搜索失败：{}", e.toString());
            return "";
        }
    }

    private static String format(JsonNode body) {
        if (body == null) return "";
        JsonNode results = body.get("results");
        if (results == null || !results.isArray() || results.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (JsonNode result : results) {
            if (count >= MAX_RESULTS) break;
            String title = result.path("title").asText("").trim();
            String url = result.path("url").asText("").trim();
            String snippet = result.path("content").asText("").trim();
            if (url.isBlank()) continue;
            count++;
            if (!title.isEmpty()) sb.append('[').append(count).append("] ").append(title).append('\n');
            sb.append(url).append('\n');
            if (!snippet.isEmpty()) sb.append(truncate(snippet, SNIPPET_LIMIT)).append('\n');
            sb.append('\n');
            if (sb.length() >= TOTAL_LIMIT) break;
        }
        String text = sb.toString().trim();
        return text.length() <= TOTAL_LIMIT ? text : text.substring(0, TOTAL_LIMIT);
    }

    private static String truncate(String value, int max) {
        if (value == null) return "";
        return value.length() <= max ? value : value.substring(0, max) + "…";
    }
}
