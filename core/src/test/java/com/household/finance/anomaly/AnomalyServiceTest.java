package com.household.finance.anomaly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Storing, listing and dismissing flags against PostgreSQL. Each test is rolled back. Data is synthetic. */
@SpringBootTest
@Transactional
class AnomalyServiceTest {

    @Autowired AnomalyService service;
    @Autowired JdbcTemplate jdbc;

    long household;
    long otherHousehold;
    long user;

    @BeforeEach
    void seed() {
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('a') RETURNING id", Long.class);
        otherHousehold = jdbc.queryForObject("INSERT INTO households (name) VALUES ('b') RETURNING id", Long.class);
        user = jdbc.queryForObject("""
                INSERT INTO app_users (household_id, email, display_name, password_hash)
                VALUES (?, 'anomaly@example.com', 'Test', 'x') RETURNING id
                """, Long.class, household);
    }

    private long expense(long hh, String date, String vendor, String amount) {
        return jdbc.queryForObject("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status)
                VALUES (?, CAST(? AS date), ?, CAST(? AS numeric), 'EXPENSE', 'STATEMENT', 'POSTED') RETURNING id
                """, Long.class, hh, date, vendor, amount);
    }

    @Test
    void aDoubleChargeIsFlaggedAndListed() {
        long second = expense(household, "2026-09-02", "ZZZ SHOP #2", "25.00");
        expense(household, "2026-09-01", "ZZZ SHOP #1", "25.00");
        AnomalyService.DetectResult result = service.detect(household);
        assertEquals(1, result.duplicates());
        var open = service.open(household);
        assertEquals(1, open.size());
        assertEquals("DUPLICATE", open.get(0).kind());
        assertEquals(second, open.get(0).transactionId());
    }

    @Test
    void detectingTwiceDoesNotCreateTheFlagTwice() {
        expense(household, "2026-09-01", "ZZZ SHOP", "25.00");
        expense(household, "2026-09-02", "ZZZ SHOP", "25.00");
        service.detect(household);
        AnomalyService.DetectResult again = service.detect(household);
        assertEquals(0, again.duplicates());
        assertEquals(1, service.open(household).size());
    }

    @Test
    void aDismissedFlagStaysDismissedAfterDetectingAgain() {
        expense(household, "2026-09-01", "ZZZ SHOP", "25.00");
        expense(household, "2026-09-02", "ZZZ SHOP", "25.00");
        service.detect(household);
        long flag = service.open(household).get(0).id();
        service.dismiss(household, flag, user);
        service.detect(household);
        assertEquals(0, service.open(household).size());
    }

    @Test
    void dismissingTwiceOrAnotherHouseholdsFlagIsRefused() {
        expense(household, "2026-09-01", "ZZZ SHOP", "25.00");
        expense(household, "2026-09-02", "ZZZ SHOP", "25.00");
        service.detect(household);
        long flag = service.open(household).get(0).id();
        assertThrows(IllegalArgumentException.class, () -> service.dismiss(otherHousehold, flag, user));
        service.dismiss(household, flag, user);
        assertThrows(IllegalArgumentException.class, () -> service.dismiss(household, flag, user));
    }

    @Test
    void oneHouseholdsSpendingNeverFlagsAnother() {
        expense(household, "2026-09-01", "ZZZ SHOP", "25.00");
        expense(otherHousehold, "2026-09-02", "ZZZ SHOP", "25.00");
        assertEquals(0, service.detect(household).duplicates());
        assertEquals(0, service.detect(otherHousehold).duplicates());
    }

    @Test
    void incomeAndTransfersAreIgnored() {
        expense(household, "2026-09-01", "ZZZ SHOP", "25.00");
        jdbc.update("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status)
                VALUES (?, DATE '2026-09-02', 'ZZZ SHOP', 25.00, 'TRANSFER_OUT', 'STATEMENT', 'POSTED')
                """, household);
        assertEquals(0, service.detect(household).duplicates());
    }
}
