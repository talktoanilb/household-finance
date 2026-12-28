package com.household.finance.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure rules, no database. Data is synthetic. */
class MatchRulesTest {

    private static MatchRules.Tx tx(long id, String date, String vendor, String amount) {
        return new MatchRules.Tx(id, LocalDate.parse(date), vendor, new BigDecimal(amount));
    }

    @Test
    void sameAmountNearbyDateAndSameShopIsProposed() {
        var pairs = MatchRules.propose(List.of(tx(1, "2026-03-10", "Zeta Grocer", "42.17")),
                List.of(tx(2, "2026-03-12", "ZETA GROCER #118", "42.17")));
        assertEquals(1, pairs.size());
        assertEquals(1, pairs.get(0).receiptId());
        assertEquals(2, pairs.get(0).statementId());
    }

    @Test
    void aDifferentAmountIsNeverProposed() {
        assertTrue(MatchRules.propose(List.of(tx(1, "2026-03-10", "Zeta Grocer", "42.17")),
                List.of(tx(2, "2026-03-10", "Zeta Grocer", "42.18"))).isEmpty());
    }

    @Test
    void theBankDateCanBeOneDayBeforeAndSevenDaysAfter() {
        var receipt = List.of(tx(1, "2026-03-10", "Zeta Grocer", "10.00"));
        assertEquals(1, MatchRules.propose(receipt, List.of(tx(2, "2026-03-09", "Zeta Grocer", "10.00"))).size());
        assertEquals(1, MatchRules.propose(receipt, List.of(tx(2, "2026-03-17", "Zeta Grocer", "10.00"))).size());
        assertTrue(MatchRules.propose(receipt, List.of(tx(2, "2026-03-08", "Zeta Grocer", "10.00"))).isEmpty());
        assertTrue(MatchRules.propose(receipt, List.of(tx(2, "2026-03-18", "Zeta Grocer", "10.00"))).isEmpty());
    }

    @Test
    void differentShopsAreNotProposed() {
        assertTrue(MatchRules.propose(List.of(tx(1, "2026-03-10", "Zeta Grocer", "10.00")),
                List.of(tx(2, "2026-03-10", "Omega Hardware", "10.00"))).isEmpty());
    }

    @Test
    void spacedAndRunTogetherNamesAgree() {
        assertTrue(MatchRules.vendorsAgree("Walmart", "WAL MART SUPERCENTER #1234"));
        assertTrue(MatchRules.vendorsAgree("Zeta Grocer Dallas", "ZETA GROCER"));
        assertTrue(!MatchRules.vendorsAgree("Ab", "Abc Store"));
        assertTrue(!MatchRules.vendorsAgree("", "Zeta"));
    }

    @Test
    void twoIdenticalReceiptsAndTwoIdenticalLinesPairOneToOne() {
        var pairs = MatchRules.propose(
                List.of(tx(1, "2026-03-10", "Zeta Cafe", "4.50"), tx(2, "2026-03-11", "Zeta Cafe", "4.50")),
                List.of(tx(3, "2026-03-10", "ZETA CAFE", "4.50"), tx(4, "2026-03-11", "ZETA CAFE", "4.50")));
        assertEquals(2, pairs.size());
        assertEquals(3, pairs.get(0).statementId());
        assertEquals(4, pairs.get(1).statementId());
    }

    @Test
    void oneReceiptIsNeverPairedWithTwoLines() {
        var pairs = MatchRules.propose(List.of(tx(1, "2026-03-10", "Zeta Cafe", "4.50")),
                List.of(tx(3, "2026-03-10", "ZETA CAFE", "4.50"), tx(4, "2026-03-11", "ZETA CAFE", "4.50")));
        assertEquals(1, pairs.size());
        assertEquals(3, pairs.get(0).statementId());
    }

    @Test
    void anExactNameWinsOverALooserNameOnTheSameAmount() {
        var pairs = MatchRules.propose(List.of(tx(1, "2026-03-10", "Zeta Grocer", "9.99")),
                List.of(tx(2, "2026-03-10", "ZETA GROCER FUEL", "9.99"), tx(3, "2026-03-12", "ZETA GROCER", "9.99")));
        assertEquals(1, pairs.size());
        assertEquals(3, pairs.get(0).statementId());
    }

    @Test
    void theReasonUsesOnlyAmountsAndDates() {
        var pairs = MatchRules.propose(List.of(tx(1, "2026-03-10", "Zeta Grocer", "42.17")),
                List.of(tx(2, "2026-03-12", "ZETA GROCER", "42.17")));
        assertEquals("Same amount 42.17, receipt dated 2026-03-10, bank line dated 2026-03-12.", pairs.get(0).reason());
    }
}
