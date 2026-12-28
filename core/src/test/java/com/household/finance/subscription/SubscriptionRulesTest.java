package com.household.finance.subscription;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Pure rules, no database. Data is synthetic. */
class SubscriptionRulesTest {

    private long nextId = 1;

    private List<SubscriptionRules.Tx> series(String vendor, LocalDate first, int count, int stepDays, String... amounts) {
        List<SubscriptionRules.Tx> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String amount = amounts[Math.min(i, amounts.length - 1)];
            list.add(new SubscriptionRules.Tx(nextId++, first.plusDays((long) i * stepDays), vendor, new BigDecimal(amount), 1L));
        }
        return list;
    }

    private List<SubscriptionRules.Tx> monthly(String vendor, int months, String... amounts) {
        List<SubscriptionRules.Tx> list = new ArrayList<>();
        for (int i = 0; i < months; i++) {
            String amount = amounts[Math.min(i, amounts.length - 1)];
            list.add(new SubscriptionRules.Tx(nextId++, LocalDate.of(2026, 1, 5).plusMonths(i), vendor, new BigDecimal(amount), 1L));
        }
        return list;
    }

    @Test
    void steadyMonthlyChargeIsASubscription() {
        var found = SubscriptionRules.detect(monthly("STREAMCO", 4, "15.99"));
        assertEquals(1, found.size());
        assertEquals("MONTHLY", found.get(0).cadence());
        assertEquals(new BigDecimal("15.99"), found.get(0).expectedAmount());
        assertEquals(LocalDate.of(2026, 4, 5), found.get(0).lastChargeOn());
        assertEquals(LocalDate.of(2026, 5, 5), found.get(0).nextRenewalOn());
    }

    @Test
    void twoChargesAreNotEnoughForMonthly() {
        assertTrue(SubscriptionRules.detect(monthly("STREAMCO", 2, "15.99")).isEmpty());
    }

    @Test
    void weeklyChargeNeedsFourCharges() {
        var weekly = series("CLEANCO", LocalDate.of(2026, 3, 1), 5, 7, "40.00");
        var found = SubscriptionRules.detect(weekly);
        assertEquals(1, found.size());
        assertEquals("WEEKLY", found.get(0).cadence());
        assertTrue(SubscriptionRules.detect(series("CLEANCO", LocalDate.of(2026, 3, 1), 3, 7, "40.00")).isEmpty());
    }

    @Test
    void annualChargeNeedsTwoCharges() {
        var annual = series("DOMAINCO", LocalDate.of(2024, 6, 1), 2, 365, "20.00");
        var found = SubscriptionRules.detect(annual);
        assertEquals(1, found.size());
        assertEquals("ANNUAL", found.get(0).cadence());
        assertEquals(LocalDate.of(2026, 6, 1), found.get(0).nextRenewalOn());
    }

    @Test
    void aBillThatVariesALotIsNotASubscription() {
        assertTrue(SubscriptionRules.detect(monthly("POWERCO", 6, "80.00", "140.00", "95.00", "210.00", "60.00", "170.00")).isEmpty());
    }

    @Test
    void irregularVisitsAreNotASubscription() {
        List<SubscriptionRules.Tx> list = new ArrayList<>();
        int[] days = {0, 9, 60, 75, 200};
        for (int d : days) {
            list.add(new SubscriptionRules.Tx(nextId++, LocalDate.of(2026, 1, 1).plusDays(d), "COFFEE SHOP", new BigDecimal("6.00"), 1L));
        }
        assertTrue(SubscriptionRules.detect(list).isEmpty());
    }

    @Test
    void repeatChargesWithinThreeDaysCountOnce() {
        List<SubscriptionRules.Tx> list = monthly("STREAMCO", 3, "10.00");
        list.add(new SubscriptionRules.Tx(nextId++, LocalDate.of(2026, 2, 6), "STREAMCO", new BigDecimal("10.00"), 1L));
        var found = SubscriptionRules.detect(list);
        assertEquals(1, found.size());
        assertEquals("MONTHLY", found.get(0).cadence());
    }

    @Test
    void vendorNamesWithStoreNumbersAreGroupedTogether() {
        List<SubscriptionRules.Tx> list = new ArrayList<>();
        list.add(new SubscriptionRules.Tx(nextId++, LocalDate.of(2026, 1, 5), "STREAMCO 8842", new BigDecimal("10.00"), 1L));
        list.add(new SubscriptionRules.Tx(nextId++, LocalDate.of(2026, 2, 5), "Streamco 1177", new BigDecimal("10.00"), 1L));
        list.add(new SubscriptionRules.Tx(nextId++, LocalDate.of(2026, 3, 5), "STREAMCO", new BigDecimal("10.00"), 1L));
        assertEquals(1, SubscriptionRules.detect(list).size());
    }

    @Test
    void aPriceIncreaseIsReported() {
        var found = SubscriptionRules.detect(monthly("STREAMCO", 5, "15.99", "15.99", "15.99", "17.99", "17.99"));
        assertEquals(1, found.size());
        assertEquals(1, found.get(0).priceChanges().size());
        var change = found.get(0).priceChanges().get(0);
        assertEquals(new BigDecimal("15.99"), change.from());
        assertEquals(new BigDecimal("17.99"), change.to());
        assertEquals(new BigDecimal("17.99"), found.get(0).expectedAmount());
    }

    @Test
    void aPriceIncreaseAfterOnlyThreeSteadyChargesIsReported() {
        var found = SubscriptionRules.detect(monthly("STREAMCO", 4, "15.99", "15.99", "15.99", "17.99"));
        assertEquals(1, found.size());
        assertEquals(1, found.get(0).priceChanges().size());
    }

    @Test
    void aBillThatJumpsEveryOtherMonthIsStillNotASubscription() {
        assertTrue(SubscriptionRules.detect(monthly("POWERCO", 4, "80.00", "140.00", "80.00", "140.00")).isEmpty());
    }

    @Test
    void pennyDifferencesAreNotPriceChanges() {
        var found = SubscriptionRules.detect(monthly("STREAMCO", 4, "15.99", "16.20", "15.99", "16.20"));
        assertEquals(1, found.size());
        assertTrue(found.get(0).priceChanges().isEmpty());
    }

    @Test
    void monthlyCostIsWorkedOutForEveryCadence() {
        assertEquals(new BigDecimal("10.00"), SubscriptionRules.monthlyCost(new BigDecimal("10"), "MONTHLY"));
        assertEquals(new BigDecimal("2.00"), SubscriptionRules.monthlyCost(new BigDecimal("24"), "ANNUAL"));
        assertEquals(new BigDecimal("173.33"), SubscriptionRules.monthlyCost(new BigDecimal("40"), "WEEKLY"));
    }

    @Test
    void severalVendorsAreSeparated() {
        List<SubscriptionRules.Tx> all = new ArrayList<>(monthly("STREAMCO", 4, "15.99"));
        all.addAll(monthly("MUSICCO", 4, "9.99"));
        var found = SubscriptionRules.detect(all);
        assertEquals(2, found.size());
        assertNotNull(found.get(0).vendorKey());
    }
}
