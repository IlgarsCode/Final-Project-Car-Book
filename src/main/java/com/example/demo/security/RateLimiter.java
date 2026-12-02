package com.example.demo.security;

import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Small in-memory sliding-window counter (per key, e.g. "contact:ip:1.2.3.4").
 * Limits apply per application instance; state is lost on restart.
 */
@Component
public class RateLimiter {

    private static final int PRUNE_THRESHOLD = 50_000;
    private static final long PRUNE_OLDER_THAN_MS = Duration.ofHours(24).toMillis();

    private final Map<String, Deque<Long>> hits = new ConcurrentHashMap<>();
    private final Clock clock;

    public RateLimiter() {
        this(Clock.systemUTC());
    }

    RateLimiter(Clock clock) {
        this.clock = clock;
    }

    /** Records a hit and returns true if fewer than {@code max} hits happened in {@code window}; otherwise false. */
    public boolean tryAcquire(String key, int max, Duration window) {
        long now = clock.millis();
        Deque<Long> q = queue(key);
        synchronized (q) {
            evict(q, now - window.toMillis());
            if (q.size() >= max) return false;
            q.addLast(now);
            return true;
        }
    }

    /** Records a hit without any limit check. */
    public void record(String key) {
        long now = clock.millis();
        Deque<Long> q = queue(key);
        synchronized (q) {
            q.addLast(now);
        }
    }

    /** Number of hits for {@code key} within {@code window}. */
    public int recentCount(String key, Duration window) {
        Deque<Long> q = hits.get(key);
        if (q == null) return 0;
        synchronized (q) {
            evict(q, clock.millis() - window.toMillis());
            return q.size();
        }
    }

    public void reset(String key) {
        hits.remove(key);
    }

    private Deque<Long> queue(String key) {
        if (hits.size() > PRUNE_THRESHOLD) prune();
        return hits.computeIfAbsent(key, k -> new ArrayDeque<>());
    }

    private static void evict(Deque<Long> q, long cutoff) {
        while (!q.isEmpty() && q.peekFirst() <= cutoff) q.pollFirst();
    }

    private void prune() {
        long cutoff = clock.millis() - PRUNE_OLDER_THAN_MS;
        hits.entrySet().removeIf(e -> {
            synchronized (e.getValue()) {
                evict(e.getValue(), cutoff);
                return e.getValue().isEmpty();
            }
        });
    }
}
