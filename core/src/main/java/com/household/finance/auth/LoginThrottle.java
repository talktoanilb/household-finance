package com.household.finance.auth;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Slows down password guessing: after 5 wrong tries for one email within 10 minutes, further tries are refused until
 * the oldest of them is more than 10 minutes old. A right password clears the count. Kept in memory, so a restart
 * clears it. Plain Java; the caller passes the time.
 */
public final class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration WINDOW = Duration.ofMinutes(10);
    private static final int MAX_KEYS = 10_000;

    private final Map<String, Deque<Instant>> failures = new HashMap<>();

    public synchronized boolean isBlocked(String key, Instant now) {
        Deque<Instant> list = failures.get(key);
        if (list == null) {
            return false;
        }
        while (!list.isEmpty() && list.peekFirst().isBefore(now.minus(WINDOW))) {
            list.pollFirst();
        }
        if (list.isEmpty()) {
            failures.remove(key);
            return false;
        }
        return list.size() >= MAX_FAILURES;
    }

    public synchronized void recordFailure(String key, Instant now) {
        if (failures.size() >= MAX_KEYS) {
            failures.clear();
        }
        failures.computeIfAbsent(key, k -> new ArrayDeque<>()).addLast(now);
    }

    public synchronized void recordSuccess(String key) {
        failures.remove(key);
    }
}
