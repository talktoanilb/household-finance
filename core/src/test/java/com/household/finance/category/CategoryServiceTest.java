package com.household.finance.category;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Rules and corrections against PostgreSQL. Each test is rolled back. Vendor names are synthetic. */
@SpringBootTest
@Transactional
class CategoryServiceTest {

    @Autowired CategoryService service;
    @Autowired JdbcTemplate jdbc;

    long household;
    long otherHousehold;

    @BeforeEach
    void seed() {
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('a') RETURNING id", Long.class);
        otherHousehold = jdbc.queryForObject("INSERT INTO households (name) VALUES ('b') RETURNING id", Long.class);
    }

    private long expense(long hh, String vendor, String category) {
        return jdbc.queryForObject("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, category_code, source, status)
                VALUES (?, DATE '2026-09-01', ?, 10.00, 'EXPENSE', ?, 'MANUAL', 'POSTED') RETURNING id
                """, Long.class, hh, vendor, category);
    }

    private String categoryOf(long id) {
        return jdbc.queryForObject("SELECT category_code FROM transactions WHERE id = ?", String.class, id);
    }

    @Test
    void aStarterRuleCategorizesAKnownVendor() {
        assertEquals("health", service.suggest(household, "CVS/PHARMACY #05123").get().categoryCode());
        assertEquals("groceries", service.suggest(household, "KROGER #482").get().categoryCode());
    }

    @Test
    void theLongestKeywordWins() {
        assertEquals("dining", service.suggest(household, "UBER EATS 8005928996").get().categoryCode());
        assertEquals("transport", service.suggest(household, "UBER TRIP").get().categoryCode());
    }

    @Test
    void anUnknownOrAmbiguousVendorIsNotGuessed() {
        assertEquals(Optional.empty(), service.suggest(household, "WALMART SUPERCENTER #1234"));
        assertEquals(Optional.empty(), service.suggest(household, "ZZZ UNKNOWN SHOP"));
        assertEquals(Optional.empty(), service.suggest(household, ""));
    }

    @Test
    void applyingRulesFillsOnlyEmptyCategories() {
        long empty = expense(household, "CVS PHARMACY #1", null);
        long set = expense(household, "CVS PHARMACY #2", "other");
        long unknown = expense(household, "ZZZ UNKNOWN SHOP", null);
        CategoryService.ApplyResult result = service.applyRules(household);
        assertEquals(1, result.categorized());
        assertEquals(1, result.stillUncategorized());
        assertEquals("health", categoryOf(empty));
        assertEquals("other", categoryOf(set));
        assertNull(categoryOf(unknown));
    }

    @Test
    void incomeAndTransfersAreNotCategorized() {
        long id = jdbc.queryForObject("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status)
                VALUES (?, DATE '2026-09-01', 'CVS PAYMENT', 10.00, 'TRANSFER_OUT', 'STATEMENT', 'POSTED') RETURNING id
                """, Long.class, household);
        assertEquals(0, service.applyRules(household).categorized());
        assertNull(categoryOf(id));
    }

    @Test
    void aCorrectionIsRememberedAndAppliedToTheSameVendor() {
        long first = expense(household, "ZZZ UNKNOWN SHOP #12", null);
        long second = expense(household, "ZZZ UNKNOWN SHOP #99", null);
        long taken = expense(household, "ZZZ UNKNOWN SHOP #7", "other");
        CategoryService.CorrectionResult result = service.correct(household, first, "home");
        assertEquals("zzz unknown shop", result.learnedKeyword());
        assertEquals(1, result.alsoCategorized());
        assertEquals("home", categoryOf(first));
        assertEquals("home", categoryOf(second));
        assertEquals("other", categoryOf(taken));
        assertEquals("LEARNED", service.suggest(household, "ZZZ UNKNOWN SHOP #500").get().source());
    }

    @Test
    void aLearnedRuleBeatsAStarterRuleForTheSameVendor() {
        long id = expense(household, "CVS PHARMACY #1", null);
        service.correct(household, id, "home");
        assertEquals("home", service.suggest(household, "CVS PHARMACY #2").get().categoryCode());
    }

    @Test
    void whatOneHouseholdTaughtDoesNotReachAnother() {
        long id = expense(household, "ZZZ UNKNOWN SHOP", null);
        service.correct(household, id, "home");
        assertTrue(service.suggest(otherHousehold, "ZZZ UNKNOWN SHOP").isEmpty());
    }

    @Test
    void aTransactionOfAnotherHouseholdCannotBeChanged() {
        long id = expense(otherHousehold, "ZZZ UNKNOWN SHOP", null);
        assertThrows(IllegalArgumentException.class, () -> service.correct(household, id, "home"));
        assertNull(categoryOf(id));
    }

    @Test
    void anUnknownCategoryIsRefused() {
        long id = expense(household, "ZZZ UNKNOWN SHOP", null);
        assertThrows(IllegalArgumentException.class, () -> service.correct(household, id, "nonsense"));
        assertThrows(IllegalArgumentException.class, () -> service.correct(household, id, " "));
        assertNull(categoryOf(id));
    }

    @Test
    void theUncategorizedListShowsTheSuggestion() {
        expense(household, "KROGER #1", null);
        expense(household, "ZZZ UNKNOWN SHOP", null);
        var list = service.uncategorized(household);
        assertEquals(2, list.size());
        assertTrue(list.stream().anyMatch(u -> "groceries".equals(u.suggestedCategory())));
        assertTrue(list.stream().anyMatch(u -> u.suggestedCategory() == null));
    }
}
