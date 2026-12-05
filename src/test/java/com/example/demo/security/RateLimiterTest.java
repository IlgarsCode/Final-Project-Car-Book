package com.example.demo.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private final AtomicLong now = new AtomicLong(1_000_000);
    private final RateLimiter limiter = new RateLimiter(new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
    });

    @Test
    void allowsUpToTheLimitWithinTheWindowThenRefuses() {
        for (int i = 0; i < 3; i++) assertThat(limiter.tryAcquire("k", 3, Duration.ofMinutes(1))).isTrue();
        assertThat(limiter.tryAcquire("k", 3, Duration.ofMinutes(1))).isFalse();
        assertThat(limiter.tryAcquire("other", 3, Duration.ofMinutes(1))).isTrue();   // keys are independent
    }

    @Test
    void hitsExpireAfterTheWindow() {
        for (int i = 0; i < 3; i++) limiter.tryAcquire("k", 3, Duration.ofMinutes(1));
        now.addAndGet(Duration.ofSeconds(61).toMillis());
        assertThat(limiter.tryAcquire("k", 3, Duration.ofMinutes(1))).isTrue();
    }

    @Test
    void recordCountAndReset() {
        limiter.record("f"); limiter.record("f");
        assertThat(limiter.recentCount("f", Duration.ofMinutes(15))).isEqualTo(2);
        limiter.reset("f");
        assertThat(limiter.recentCount("f", Duration.ofMinutes(15))).isZero();
    }
}
