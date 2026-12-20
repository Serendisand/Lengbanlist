package org.leng.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RateLimiterTest {

    @Test
    void limitsAfterMaxRequestsInWindow() {
        RateLimiter limiter = new RateLimiter();
        limiter.reload(2, 60_000L);
        assertFalse(limiter.isRateLimited("1.2.3.4"));
        assertFalse(limiter.isRateLimited("1.2.3.4"));
        assertTrue(limiter.isRateLimited("1.2.3.4"));
    }

    @Test
    void differentIpsAreCountedSeparately() {
        RateLimiter limiter = new RateLimiter();
        limiter.reload(1, 60_000L);
        assertFalse(limiter.isRateLimited("1.2.3.4"));
        assertTrue(limiter.isRateLimited("1.2.3.4"));
        assertFalse(limiter.isRateLimited("5.6.7.8"));
    }

    @Test
    void reloadIgnoresNonPositiveValues() {
        RateLimiter limiter = new RateLimiter();
        limiter.reload(1, 60_000L);
        limiter.reload(0, -1L);
        assertFalse(limiter.isRateLimited("1.2.3.4"));
        assertTrue(limiter.isRateLimited("1.2.3.4"));
    }
}
