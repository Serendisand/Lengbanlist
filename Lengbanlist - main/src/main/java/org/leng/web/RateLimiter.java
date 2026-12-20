package org.leng.web;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class RateLimiter {

    public static final int DEFAULT_MAX_REQUESTS = 60;
    public static final long DEFAULT_WINDOW_MS = 60_000L;
    private static final int MAX_TRACKED_IPS = 8192;

    private final ConcurrentHashMap<String, AtomicLongArray> requests = new ConcurrentHashMap<>();
    private final AtomicInteger maxRequests = new AtomicInteger(DEFAULT_MAX_REQUESTS);
    private final AtomicLong windowMs = new AtomicLong(DEFAULT_WINDOW_MS);

    public boolean isRateLimited(String ip) {
        if (requests.size() > 1024) cleanup();
        // 极端情况下被大量不同 IP 刷接口时，宁可丢弃计数也不能让内存无限涨
        if (requests.size() > MAX_TRACKED_IPS) requests.clear();
        long now = System.currentTimeMillis();
        long window = windowMs.get();
        AtomicLongArray window0 = requests.compute(ip, (key, val) -> {
            if (val == null || now - val.get(0) > window) {
                return new AtomicLongArray(new long[]{now, 1});
            }
            val.getAndIncrement(1);
            return val;
        });
        return window0.get(1) > maxRequests.get();
    }

    public void cleanup() {
        long cutoff = System.currentTimeMillis() - windowMs.get();
        requests.entrySet().removeIf(e -> e.getValue().get(0) < cutoff);
    }

    public void reload(int maxRequests, long windowMs) {
        if (maxRequests > 0) this.maxRequests.set(maxRequests);
        if (windowMs > 0) this.windowMs.set(windowMs);
    }
}
