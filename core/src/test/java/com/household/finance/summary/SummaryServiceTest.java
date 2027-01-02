package com.household.finance.summary;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Monthly totals against PostgreSQL. Each test is rolled back. Data is synthetic. */
@SpringBootTest
@Transactional
class SummaryServiceTest {

    @Autowired SummaryService service;
    @Autowired JdbcTemplate jdbc;

    long household;
    long otherHousehold;

    @BeforeEach
    void seed() {
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('a') RETURNING id", Long.class);
        otherHousehold = jdbc.queryForObject("INSERT INTO households (name) VALUES ('b') RETURNING id", Long.class);
    }

    private long tx(long hh, String source, String date, String vendor, String amount, String direction, String category) {
        return jdbc.queryForObject("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status, category_code)
                VALUES (?, CAST(? AS date), ?, CAST(? AS numeric), ?, ?, 'POSTED', ?) RETURNING id
                """, Long.class, hh, date, vendor, amount, direction, source, category);
    }

    private static void money(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    @Test
    void totalsAreAddedUpByCategoryAndSortedBiggestFirst() {
        tx(household, "STATEMENT", "2026-11-03", "Zeta Grocer", "40.00", "EXPENSE", "groceries");
        tx(household, "STATEMENT", "2026-11-10", "Zeta Grocer", "60.00", "EXPENSE", "groceries");
        tx(household, "STATEMENT", "2026-11-12", "Omega Power", "120.00", "EXPENSE", "utilities");
        tx(household, "STATEMENT", "2026-11-15", "Payroll", "2000.00", "INCOME", null);
        var s = service.summary(household, "2026-11");
        assertEquals("2026-11", s.month());
        money("220.00", s.spent());
        money("2000.00", s.income());
        assertEquals(2, s.categories().size());
        assertEquals("utilities", s.categories().get(0).code());
        money("120.00", s.categories().get(0).total());
        money("100.00", s.categories().get(1).total());
    }

    @Test
    void spendingWithNoCategoryIsShownAsItsOwnRow() {
        tx(household, "STATEMENT", "2026-11-03", "Mystery", "9.50", "EXPENSE", null);
        var s = service.summary(household, "2026-11");
        assertEquals(1, s.categories().size());
        assertNull(s.categories().get(0).code());
        assertEquals("No category yet", s.categories().get(0).label());
    }

    @Test
    void aMatchedReceiptIsNotCountedTwice() {
        long receipt = tx(household, "PHOTO", "2026-11-03", "Zeta Grocer", "42.17", "EXPENSE", "groceries");
        long line = tx(household, "STATEMENT", "2026-11-05", "ZETA GROCER", "42.17", "EXPENSE", "groceries");
        jdbc.update("UPDATE transactions SET matched_to_id = ? WHERE id = ?", line, receipt);
        money("42.17", service.summary(household, "2026-11").spent());
    }

    @Test
    void transfersAreNotSpending() {
        tx(household, "STATEMENT", "2026-11-03", "Card payment", "500.00", "TRANSFER_OUT", null);
        tx(household, "STATEMENT", "2026-11-03", "Card payment", "500.00", "TRANSFER_IN", null);
        tx(household, "STATEMENT", "2026-11-04", "Zeta Grocer", "10.00", "EXPENSE", "groceries");
        var s = service.summary(household, "2026-11");
        money("10.00", s.spent());
        money("0", s.income());
    }

    @Test
    void theMonthBoundariesAreExact() {
        tx(household, "STATEMENT", "2026-10-31", "Zeta", "1.00", "EXPENSE", "groceries");
        tx(household, "STATEMENT", "2026-11-01", "Zeta", "2.00", "EXPENSE", "groceries");
        tx(household, "STATEMENT", "2026-11-30", "Zeta", "4.00", "EXPENSE", "groceries");
        tx(household, "STATEMENT", "2026-12-01", "Zeta", "8.00", "EXPENSE", "groceries");
        var s = service.summary(household, "2026-11");
        money("6.00", s.spent());
        money("1.00", s.previousMonthSpent());
    }

    @Test
    void theMonthDefaultsToTheNewestWithData() {
        tx(household, "STATEMENT", "2026-09-03", "Zeta", "5.00", "EXPENSE", "groceries");
        tx(household, "STATEMENT", "2026-11-03", "Zeta", "7.00", "EXPENSE", "groceries");
        var s = service.summary(household, null);
        assertEquals("2026-11", s.month());
        assertEquals(java.util.List.of("2026-11", "2026-09"), s.months());
        money("7.00", s.spent());
    }

    @Test
    void aHouseholdWithNoDataGetsAnEmptySummary() {
        var s = service.summary(household, null);
        assertNull(s.month());
        assertEquals(0, s.categories().size());
        money("0", s.spent());
    }

    @Test
    void anotherHouseholdsSpendingIsNeverIncluded() {
        tx(household, "STATEMENT", "2026-11-03", "Zeta", "5.00", "EXPENSE", "groceries");
        tx(otherHousehold, "STATEMENT", "2026-11-03", "Zeta", "999.00", "EXPENSE", "groceries");
        money("5.00", service.summary(household, "2026-11").spent());
        assertEquals(java.util.List.of("2026-11"), service.months(household));
    }

    @Test
    void aBadMonthIsAPlainMessage() {
        assertThrows(IllegalArgumentException.class, () -> service.summary(household, "December"));
        assertThrows(IllegalArgumentException.class, () -> service.summary(household, "2026-13"));
    }
}
