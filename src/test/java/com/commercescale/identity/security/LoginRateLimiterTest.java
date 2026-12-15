
package com.commercescale.identity.security;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class LoginRateLimiterTest {

    private LoginRateLimiter loginRateLimiter;

    @BeforeEach
    void setUp() {
        loginRateLimiter = new LoginRateLimiter();
    }

    @Test
    void shouldAllowFirstFiveRequests() {

        String clientIp = "192.168.1.10";

        for (int i = 0; i < 5; i++) {
            LoginRateLimiter.RateLimitResult result =
                    loginRateLimiter.checkLimit(clientIp);

            assertTrue(result.allowed());
            assertEquals(0, result.retryAfterSeconds());
        }
    }

    @Test
    void shouldRejectSixthRequest() {

        String clientIp = "192.168.1.10";

        for (int i = 0; i < 5; i++) {
            loginRateLimiter.checkLimit(clientIp);
        }

        LoginRateLimiter.RateLimitResult result =
                loginRateLimiter.checkLimit(clientIp);

        assertFalse(result.allowed());
        assertTrue(result.retryAfterSeconds() > 0);
        assertTrue(result.retryAfterSeconds() <= 60);
    }

    @Test
    void shouldTrackDifferentIpsSeparately() {

        LoginRateLimiter.RateLimitResult firstIp =
                loginRateLimiter.checkLimit("192.168.1.10");

        LoginRateLimiter.RateLimitResult secondIp =
                loginRateLimiter.checkLimit("192.168.1.11");

        assertTrue(firstIp.allowed());
        assertTrue(secondIp.allowed());
    }

    @Test
    void shouldNotBlockAnotherIpWhenOneIpExceedsLimit() {

        String blockedIp = "192.168.1.10";

        for (int i = 0; i < 6; i++) {
            loginRateLimiter.checkLimit(blockedIp);
        }

        LoginRateLimiter.RateLimitResult result =
                loginRateLimiter.checkLimit("192.168.1.11");

        assertTrue(result.allowed());
    }

    @Test
    void shouldReturnRetryAfterBetweenOneAndSixtySeconds() {

        String clientIp = "192.168.1.10";

        for (int i = 0; i < 6; i++) {
            loginRateLimiter.checkLimit(clientIp);
        }

        LoginRateLimiter.RateLimitResult result =
                loginRateLimiter.checkLimit(clientIp);

        assertFalse(result.allowed());
        assertTrue(result.retryAfterSeconds() >= 1);
        assertTrue(result.retryAfterSeconds() <= 60);
    }


    @Test
    void shouldRejectNewIpsWhenTrackingCapacityIsReached() {
        for (int i = 0; i < 10_000; i++) {
            var result = loginRateLimiter.checkLimit("192.168." + (i / 256)
                    + "." + (i % 256));

            assertTrue(result.allowed(),
                    "IP number " + i + " should be admitted");
        }

        var result = loginRateLimiter.checkLimit("203.0.113.1");

        assertFalse(result.allowed());
        assertEquals(60, result.retryAfterSeconds());
    }

    @Test
    void shouldEnforceLimitUnderConcurrentRequests() throws Exception {

        String clientIp = "192.168.1.50";
        int totalRequests = 20;

        ExecutorService executor =
                Executors.newFixedThreadPool(totalRequests);

        CountDownLatch startSignal = new CountDownLatch(1);

        try {
            List<Future<Boolean>> futures = new ArrayList<>();

            for (int i = 0; i < totalRequests; i++) {
                futures.add(executor.submit(() -> {
                    startSignal.await();

                    return loginRateLimiter
                            .checkLimit(clientIp)
                            .allowed();
                }));
            }

            startSignal.countDown();

            int allowedRequests = 0;

            for (Future<Boolean> future : futures) {
                if (future.get()) {
                    allowedRequests++;
                }
            }

            assertEquals(5, allowedRequests);

        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void shouldAllowRequestsAgainAfterWindowExpires() {

        AtomicLong clock = new AtomicLong(0);

        LoginRateLimiter limiter =
                new LoginRateLimiter(clock::get);

        String clientIp = "192.168.1.60";

        // First five requests should succeed.
        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.checkLimit(clientIp).allowed());
        }

        // Sixth request should be rejected.
        assertFalse(limiter.checkLimit(clientIp).allowed());

        // Advance the test clock by exactly 60 seconds.
        clock.addAndGet(60_000_000_000L);

        // A new window should allow requests again.
        var result = limiter.checkLimit(clientIp);

        assertTrue(result.allowed());
        assertEquals(0, result.retryAfterSeconds());
    }

}
