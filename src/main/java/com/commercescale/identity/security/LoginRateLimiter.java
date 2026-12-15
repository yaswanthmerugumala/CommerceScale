
package com.commercescale.identity.security;

import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

@Component
public class LoginRateLimiter {

    private static final int MAX_ATTEMPTS = 5;
    private static final long WINDOW_NANOS = 60_000_000_000L;
    private static final int CLEANUP_INTERVAL = 256;
    private static final int MAX_TRACKED_IPS = 10_000;

    private final ConcurrentHashMap<String, Window> attempts =
            new ConcurrentHashMap<>();

    private final AtomicLong requestCounter = new AtomicLong();

    private final Object capacityLock = new Object();

    private final LongSupplier nanoTime;

    public LoginRateLimiter() {
        this(System::nanoTime);
    }

    LoginRateLimiter(LongSupplier nanoTime) {
        this.nanoTime = Objects.requireNonNull(nanoTime);
    }

    public RateLimitResult checkLimit(String clientIp) {
        long now = nanoTime.getAsLong();

        if (requestCounter.incrementAndGet() % CLEANUP_INTERVAL == 0) {
            cleanupExpiredEntries(now);
        }

        while (true) {
            AtomicReference<RateLimitResult> result =
                    new AtomicReference<>();

            attempts.computeIfPresent(clientIp, (ip, current) -> {
                Window updated;

                if (now - current.windowStart() >= WINDOW_NANOS) {
                    updated = new Window(now, 1);
                } else {
                    updated = new Window(
                            current.windowStart(),
                            Math.min(current.attempts() + 1,
                                    MAX_ATTEMPTS + 1)
                    );
                }

                result.set(toResult(updated, now));
                return updated;
            });

            if (result.get() != null) {
                return result.get();
            }

            synchronized (capacityLock) {
                if (attempts.containsKey(clientIp)) {
                    continue;
                }

                cleanupExpiredEntries(now);

                if (attempts.size() >= MAX_TRACKED_IPS) {
                    return new RateLimitResult(false, 60);
                }

                attempts.put(clientIp, new Window(now, 1));
                return new RateLimitResult(true, 0);
            }
        }
    }

    private RateLimitResult toResult(Window window, long now) {
        if (window.attempts() <= MAX_ATTEMPTS) {
            return new RateLimitResult(true, 0);
        }

        long elapsed = now - window.windowStart();
        long remainingNanos = WINDOW_NANOS - elapsed;

        long retryAfterSeconds = Math.max(
                1,
                (remainingNanos + 999_999_999L) / 1_000_000_000L
        );

        return new RateLimitResult(false, retryAfterSeconds);
    }

    private void cleanupExpiredEntries(long now) {
        attempts.entrySet().removeIf(entry ->
                now - entry.getValue().windowStart() >= WINDOW_NANOS
        );
    }

    public record RateLimitResult(
            boolean allowed,
            long retryAfterSeconds
    ) {}

    private record Window(long windowStart, int attempts) {}
}
