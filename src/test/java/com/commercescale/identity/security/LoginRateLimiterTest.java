
package com.commercescale.identity.security;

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

}
