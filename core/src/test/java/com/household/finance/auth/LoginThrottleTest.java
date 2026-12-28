package com.household.finance.auth;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Pure tests, no database. */
class LoginThrottleTest {

    private static final Instant T0 = Instant.parse("2026-12-27T12:00:00Z");

    @Test
    void fiveWrongTriesBlockTheSixth() {
        LoginThrottle t = new LoginThrottle();
        for (int i = 0; i < 4; i++) {
            t.recordFailure("a@example.com", T0.plusSeconds(i));
        }
        assertTrue(!t.isBlocked("a@example.com", T0.plusSeconds(5)));
        t.recordFailure("a@example.com", T0.plusSeconds(5));
        assertTrue(t.isBlocked("a@example.com", T0.plusSeconds(6)));
    }

    @Test
    void theBlockEndsTenMinutesAfterTheEarlyFailures() {
        LoginThrottle t = new LoginThrottle();
        for (int i = 0; i < 5; i++) {
            t.recordFailure("a@example.com", T0);
        }
        assertTrue(t.isBlocked("a@example.com", T0.plusSeconds(599)));
        assertTrue(!t.isBlocked("a@example.com", T0.plusSeconds(601)));
    }

    @Test
    void aRightPasswordClearsTheCount() {
        LoginThrottle t = new LoginThrottle();
        for (int i = 0; i < 5; i++) {
            t.recordFailure("a@example.com", T0);
        }
        t.recordSuccess("a@example.com");
        assertTrue(!t.isBlocked("a@example.com", T0.plusSeconds(1)));
    }

    @Test
    void otherEmailsAreNotAffected() {
        LoginThrottle t = new LoginThrottle();
        for (int i = 0; i < 5; i++) {
            t.recordFailure("a@example.com", T0);
        }
        assertTrue(!t.isBlocked("b@example.com", T0.plusSeconds(1)));
    }
}
