package org.leng.web;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoginAttemptGuardTest {

    private static final long WINDOW = 60_000L;
    private static final long LOCKOUT = 300_000L;

    @Test
    void locksAfterMaxFailuresAndReleasesAfterLockout() {
        LoginAttemptGuard guard = new LoginAttemptGuard(true, 3, WINDOW, LOCKOUT);
        long now = 1_000_000L;

        guard.recordFailure("1.2.3.4", now);
        guard.recordFailure("1.2.3.4", now + 1000);
        assertEquals(0L, guard.lockedForMillis("1.2.3.4", now + 2000));

        guard.recordFailure("1.2.3.4", now + 2000);
        assertEquals(LOCKOUT, guard.lockedForMillis("1.2.3.4", now + 2000));
        assertTrue(guard.lockedForMillis("1.2.3.4", now + 2000 + LOCKOUT - 1) > 0);

        assertEquals(0L, guard.lockedForMillis("1.2.3.4", now + 2000 + LOCKOUT));
    }

    @Test
    void successResetsFailures() {
        LoginAttemptGuard guard = new LoginAttemptGuard(true, 2, WINDOW, LOCKOUT);
        long now = 5_000L;
        guard.recordFailure("ip", now);
        guard.recordSuccess("ip");
        guard.recordFailure("ip", now + 10);
        assertEquals(0L, guard.lockedForMillis("ip", now + 20));
    }

    @Test
    void failuresOutsideWindowDoNotAccumulate() {
        LoginAttemptGuard guard = new LoginAttemptGuard(true, 2, WINDOW, LOCKOUT);
        guard.recordFailure("ip", 0);
        guard.recordFailure("ip", WINDOW + 1);
        assertEquals(0L, guard.lockedForMillis("ip", WINDOW + 2));
    }

    @Test
    void disabledGuardNeverLocks() {
        LoginAttemptGuard guard = new LoginAttemptGuard(false, 1, WINDOW, LOCKOUT);
        for (int i = 0; i < 10; i++) {
            guard.recordFailure("ip", 1000);
        }
        assertEquals(0L, guard.lockedForMillis("ip", 1000));
    }

    @Test
    void differentIpsAreIndependent() {
        LoginAttemptGuard guard = new LoginAttemptGuard(true, 1, WINDOW, LOCKOUT);
        guard.recordFailure("a", 1000);
        assertEquals(0L, guard.lockedForMillis("b", 1000));
        assertTrue(guard.lockedForMillis("a", 1000) > 0);
    }
}
