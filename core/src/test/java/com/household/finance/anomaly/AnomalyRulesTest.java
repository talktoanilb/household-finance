package com.household.finance.anomaly;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.household.finance.anomaly.AnomalyRules.Found;
import com.household.finance.anomaly.AnomalyRules.Tx;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The checks on plain lists, no database. All vendors and amounts are synthetic. */
class AnomalyRulesTest {

    private static long nextId = 1;

    private static Tx tx(String date, String vendor, String amount, Long account, String category, String source) {
        return new Tx(nextId++, LocalDate.parse(date), vendor, new BigDecimal(amount), account, category, source);
    }

    private static Tx tx(String date, String vendor, String amount) {
        return tx(date, vendor, amount, 1L, null, "STATEMENT");
    }

    private static long count(List<Found> found, String kind) {
        return found.stream().filter(f -> f.kind().equals(kind)).count();
    }

    // ---- duplicates ----

    @Test
    void theSameChargeTwiceWithinDaysFlagsTheLaterOne() {
        Tx first = tx("2026-09-01", "ZZZ SHOP #1", "25.00");
        Tx second = tx("2026-09-03", "ZZZ SHOP #2", "25.00");
        List<Found> found = AnomalyRules.duplicates(List.of(first, second));
        assertEquals(1, found.size());
        assertEquals(second.id(), found.get(0).transactionId());
        assertTrue(found.get(0).reason().contains("2026-09-01"));
    }

    @Test
    void aDifferentAmountVendorAccountOrSourceIsNotADuplicate() {
        List<Tx> spending = List.of(
                tx("2026-09-01", "ZZZ SHOP", "25.00"),
                tx("2026-09-01", "ZZZ SHOP", "25.01"),
                tx("2026-09-01", "OTHER SHOP", "25.00"),
                tx("2026-09-01", "ZZZ SHOP", "25.00", 2L, null, "STATEMENT"),
                tx("2026-09-01", "ZZZ SHOP", "25.00", 1L, null, "PHOTO"));
        // Only the first and the last-but-one share vendor, amount, account and source with nothing else.
        assertEquals(0, AnomalyRules.duplicates(spending).size());
    }

    @Test
    void chargesFarApartAreNotDuplicates() {
        assertEquals(0, AnomalyRules.duplicates(List.of(
                tx("2026-08-01", "ZZZ SHOP", "9.99"), tx("2026-09-01", "ZZZ SHOP", "9.99"))).size());
    }

    @Test
    void aReasonNeverContainsTheVendorText() {
        Found f = AnomalyRules.duplicates(List.of(
                tx("2026-09-01", "SECRET VENDOR", "5.00"), tx("2026-09-01", "SECRET VENDOR", "5.00"))).get(0);
        assertTrue(!f.reason().toLowerCase().contains("secret"));
    }

    // ---- outliers ----

    private static List<Tx> groceries(int count, String amount) {
        List<Tx> out = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            out.add(tx("2026-08-" + String.format("%02d", i + 1), "ZZZ GROCER " + (char) ('A' + i), amount, 1L, "groceries", "STATEMENT"));
        }
        return out;
    }

    @Test
    void aMuchLargerChargeInACategoryWithHistoryIsFlagged() {
        List<Tx> spending = groceries(8, "100.00");
        Tx big = tx("2026-09-10", "ZZZ GROCER BIG", "700.00", 1L, "groceries", "STATEMENT");
        spending.add(big);
        List<Found> found = AnomalyRules.outliers(spending);
        assertEquals(1, found.size());
        assertEquals(big.id(), found.get(0).transactionId());
        assertEquals("HIGH", found.get(0).severity());
        assertTrue(found.get(0).reason().contains("700.00") && found.get(0).reason().contains("100.00"));
    }

    @Test
    void aModerateJumpIsMediumSeverity() {
        List<Tx> spending = groceries(8, "100.00");
        spending.add(tx("2026-09-10", "ZZZ GROCER BIG", "350.00", 1L, "groceries", "STATEMENT"));
        assertEquals("MEDIUM", AnomalyRules.outliers(spending).get(0).severity());
    }

    @Test
    void tooLittleHistoryProposesNoOutlier() {
        List<Tx> spending = groceries(7, "100.00");
        spending.add(tx("2026-09-10", "ZZZ GROCER BIG", "900.00", 1L, "groceries", "STATEMENT"));
        assertEquals(0, AnomalyRules.outliers(spending).size());
    }

    @Test
    void aSmallAbsoluteJumpIsNotAnOutlier() {
        List<Tx> spending = groceries(8, "5.00");
        spending.add(tx("2026-09-10", "ZZZ SNACK", "20.00", 1L, "groceries", "STATEMENT"));
        assertEquals(0, AnomalyRules.outliers(spending).size());
    }

    @Test
    void uncategorizedSpendingIsNeverAnOutlier() {
        List<Tx> spending = new ArrayList<>();
        for (int i = 0; i < 9; i++) {
            spending.add(tx("2026-08-" + String.format("%02d", i + 1), "ZZZ SHOP " + i, "10.00"));
        }
        spending.add(tx("2026-09-10", "ZZZ SHOP X", "999.00"));
        assertEquals(0, AnomalyRules.outliers(spending).size());
    }

    @Test
    void oldChargesAreNotReflagged() {
        List<Tx> spending = groceries(8, "100.00");
        spending.add(tx("2026-02-01", "ZZZ GROCER OLD BIG", "900.00", 1L, "groceries", "STATEMENT"));
        spending.add(tx("2026-09-10", "ZZZ GROCER LATEST", "100.00", 1L, "groceries", "STATEMENT"));
        assertEquals(0, AnomalyRules.outliers(spending).size());
    }

    // ---- new vendors ----

    @Test
    void aNewVendorAfterALongHistoryIsFlaggedLow() {
        Tx fresh = tx("2026-09-10", "BRAND NEW SHOP", "12.00");
        List<Found> found = AnomalyRules.newVendors(List.of(
                tx("2026-01-01", "OLD SHOP", "10.00"), tx("2026-09-01", "OLD SHOP", "10.00"), fresh));
        assertEquals(1, found.size());
        assertEquals(fresh.id(), found.get(0).transactionId());
        assertEquals("LOW", found.get(0).severity());
    }

    @Test
    void aShortHistoryNeverFlagsNewVendors() {
        assertEquals(0, AnomalyRules.newVendors(List.of(
                tx("2026-08-01", "OLD SHOP", "10.00"), tx("2026-09-10", "BRAND NEW SHOP", "12.00"))).size());
    }

    @Test
    void aVendorSeenEarlierIsNotNew() {
        assertEquals(0, AnomalyRules.newVendors(List.of(
                tx("2026-01-01", "OLD SHOP #1", "10.00"), tx("2026-09-10", "OLD SHOP #2", "12.00"))).size());
    }

    @Test
    void aVendorWhoseFirstChargeIsLongAgoIsNotNew() {
        assertEquals(0, AnomalyRules.newVendors(List.of(
                tx("2026-01-01", "OLD SHOP", "10.00"), tx("2026-05-01", "MIDDLE SHOP", "12.00"),
                tx("2026-09-10", "OLD SHOP", "10.00"))).size());
    }

    // ---- everything ----

    @Test
    void emptySpendingFindsNothing() {
        assertEquals(0, AnomalyRules.all(List.of()).size());
    }

    @Test
    void allCombinesTheThreeChecks() {
        List<Tx> spending = new ArrayList<>(groceries(8, "100.00"));
        spending.add(tx("2026-01-01", "OLD SHOP", "10.00"));
        spending.add(tx("2026-09-10", "ZZZ GROCER BIG", "700.00", 1L, "groceries", "STATEMENT"));
        spending.add(tx("2026-09-11", "DUP SHOP", "7.00"));
        spending.add(tx("2026-09-12", "DUP SHOP", "7.00"));
        List<Found> found = AnomalyRules.all(spending);
        assertEquals(1, count(found, "DUPLICATE"));
        assertEquals(1, count(found, "OUTLIER"));
        assertTrue(count(found, "NEW_VENDOR") >= 1);
    }
}
