package io.github.cn3shy.dounai.core;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 豆奶页按 IP 的消息频率限制（滑动窗口，内存计数）。
 *
 * <p>只挡脚本刷 token：豆奶页直连厂商后每条消息都是真钱，公开页需要这道闸。
 * 计数在内存里，重启归零；本项目是单进程单容器，不需要共享存储。
 * 用滑动窗口而不是固定窗口，避免"整分钟边界前连发"绕过限制。
 */
@Service
public class RateLimiter {
    /** 最多跟踪多少个 IP；超出后新 IP 直接放行，避免伪造来源把内存撑爆。 */
    static final int MAX_TRACKED_IPS = 100_000;
    static final long WINDOW_MS = 60_000;

    /** 一个 IP 的窗口内请求时间戳；窗口 = 最近 WINDOW_MS。 */
    private static final class Bucket {
        final ArrayDeque<Long> timestamps = new ArrayDeque<>();
    }

    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();
    private final SettingsService settings;

    public RateLimiter(SettingsService settings) {
        this.settings = settings;
    }

    /**
     * 尝试为一次消息记账。
     *
     * @return true = 放行；false = 超出上限
     */
    public boolean tryAcquire(String ip) {
        // 限流关闭或拿不到 IP（本地调试、反代配置特殊）时不拦截
        if (ip == null || ip.isEmpty()) return true;
        int limit = settings.getPageRateLimit();
        if (limit <= 0) return true;

        Bucket bucket;
        if (buckets.size() >= MAX_TRACKED_IPS) {
            // 已到容量上限：老 IP 照常计数，新 IP 放行且不入表
            bucket = buckets.get(ip);
            if (bucket == null) return true;
        } else {
            bucket = buckets.computeIfAbsent(ip, key -> new Bucket());
        }

        long now = System.currentTimeMillis();
        synchronized (bucket) {
            long cutoff = now - WINDOW_MS;
            while (!bucket.timestamps.isEmpty() && bucket.timestamps.peekFirst() <= cutoff) {
                bucket.timestamps.pollFirst();
            }
            if (bucket.timestamps.size() >= limit) return false;
            bucket.timestamps.addLast(now);
            return true;
        }
    }

    /** 定期清掉窗口外的空桶，Map 不会只增不减。 */
    @Scheduled(fixedDelay = 300_000)
    public void evictStale() {
        long cutoff = System.currentTimeMillis() - WINDOW_MS;
        buckets.entrySet().removeIf(entry -> {
            Bucket bucket = entry.getValue();
            synchronized (bucket) {
                return bucket.timestamps.isEmpty() || bucket.timestamps.peekLast() <= cutoff;
            }
        });
    }
}
