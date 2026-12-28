package com.household.finance.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Proposing, confirming and rejecting matches against PostgreSQL. Each test is rolled back. Data is synthetic. */
@SpringBootTest
@Transactional
class MatchServiceTest {

    @Autowired MatchService service;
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
                VALUES (?, 'match@example.com', 'Test', 'x') RETURNING id
                """, Long.class, household);
    }

    private long tx(long hh, String source, String date, String vendor, String amount, String category) {
        return jdbc.queryForObject("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status, category_code)
                VALUES (?, CAST(? AS date), ?, CAST(? AS numeric), 'EXPENSE', ?, 'POSTED', ?) RETURNING id
                """, Long.class, hh, date, vendor, amount, source, category);
    }

    @Test
    void aReceiptAndItsBankLineAreProposedAndListed() {
        long receipt = tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", "groceries");
        long line = tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER #118", "42.17", null);
        assertEquals(1, service.propose(household).proposed());
        var open = service.open(household);
        assertEquals(1, open.size());
        assertEquals(receipt, open.get(0).receipt().transactionId());
        assertEquals(line, open.get(0).statement().transactionId());
    }

    @Test
    void proposingTwiceDoesNotRepeatTheProposal() {
        tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        assertEquals(0, service.propose(household).proposed());
        assertEquals(1, service.open(household).size());
    }

    @Test
    void confirmingLinksTheReceiptAndPassesOnItsCategory() {
        long receipt = tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", "groceries");
        long line = tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        service.confirm(household, service.open(household).get(0).id(), user);
        assertEquals(line, jdbc.queryForObject("SELECT matched_to_id FROM transactions WHERE id = ?", Long.class, receipt));
        assertEquals("groceries", jdbc.queryForObject("SELECT category_code FROM transactions WHERE id = ?", String.class, line));
        assertEquals(0, service.open(household).size());
    }

    @Test
    void confirmingKeepsACategoryTheBankLineAlreadyHas() {
        tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", "groceries");
        long line = tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", "home");
        service.propose(household);
        service.confirm(household, service.open(household).get(0).id(), user);
        assertEquals("home", jdbc.queryForObject("SELECT category_code FROM transactions WHERE id = ?", String.class, line));
    }

    @Test
    void aTurnedDownPairIsNotProposedAgain() {
        tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        service.reject(household, service.open(household).get(0).id(), user);
        assertEquals(0, service.propose(household).proposed());
        assertEquals(0, service.open(household).size());
    }

    @Test
    void undoingAConfirmedMatchFreesTheReceipt() {
        long receipt = tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        long id = service.open(household).get(0).id();
        service.confirm(household, id, user);
        service.reject(household, id, user);
        assertNull(jdbc.queryForObject("SELECT matched_to_id FROM transactions WHERE id = ?", Long.class, receipt));
    }

    @Test
    void aDecidedMatchCannotBeConfirmedTwice() {
        tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        long id = service.open(household).get(0).id();
        service.confirm(household, id, user);
        assertThrows(IllegalArgumentException.class, () -> service.confirm(household, id, user));
    }

    @Test
    void anotherHouseholdCannotSeeOrDecideIt() {
        tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        long id = service.open(household).get(0).id();
        assertEquals(0, service.open(otherHousehold).size());
        assertThrows(IllegalArgumentException.class, () -> service.confirm(otherHousehold, id, user));
        assertThrows(IllegalArgumentException.class, () -> service.reject(otherHousehold, id, user));
    }

    @Test
    void receiptsAndLinesOfAnotherHouseholdAreNeverPaired() {
        tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(otherHousehold, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        assertEquals(0, service.propose(household).proposed());
    }

    @Test
    void aMatchedReceiptIsLeftOutOfSubscriptionAndAnomalyChecks() {
        long receipt = tx(household, "PHOTO", "2026-03-10", "Zeta Grocer", "42.17", null);
        tx(household, "STATEMENT", "2026-03-12", "ZETA GROCER", "42.17", null);
        service.propose(household);
        service.confirm(household, service.open(household).get(0).id(), user);
        assertEquals(1, jdbc.queryForObject("""
                SELECT count(*) FROM transactions WHERE household_id = ? AND direction = 'EXPENSE' AND matched_to_id IS NULL
                """, Integer.class, household));
        assertEquals(receipt, jdbc.queryForObject("SELECT id FROM transactions WHERE household_id = ? AND matched_to_id IS NOT NULL",
                Long.class, household));
    }
}
