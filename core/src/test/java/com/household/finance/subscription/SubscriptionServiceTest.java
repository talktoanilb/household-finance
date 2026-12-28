package com.household.finance.subscription;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Detecting, listing and updating subscriptions against PostgreSQL. Each test is rolled back. Data is synthetic. */
@SpringBootTest
@Transactional
class SubscriptionServiceTest {

    @Autowired SubscriptionService service;
    @Autowired JdbcTemplate jdbc;

    long household;
    long otherHousehold;

    @BeforeEach
    void seed() {
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('a') RETURNING id", Long.class);
        otherHousehold = jdbc.queryForObject("INSERT INTO households (name) VALUES ('b') RETURNING id", Long.class);
    }

    private long expense(long hh, String date, String vendor, String amount) {
        return jdbc.queryForObject("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status)
                VALUES (?, CAST(? AS date), ?, CAST(? AS numeric), 'EXPENSE', 'STATEMENT', 'POSTED') RETURNING id
                """, Long.class, hh, date, vendor, amount);
    }

    private void streamingFor(long hh, String... amounts) {
        for (int i = 0; i < amounts.length; i++) {
            expense(hh, LocalDate.of(2026, 1, 5).plusMonths(i).toString(), "STREAMCO", amounts[i]);
        }
    }

    @Test
    void aMonthlyChargeBecomesAnActiveSubscription() {
        streamingFor(household, "15.99", "15.99", "15.99");
        SubscriptionService.DetectResult result = service.detect(household);
        assertEquals(1, result.added());
        var overview = service.overview(household);
        assertEquals(1, overview.subscriptions().size());
        assertEquals("MONTHLY", overview.subscriptions().get(0).cadence());
        assertEquals("ACTIVE", overview.subscriptions().get(0).status());
        assertEquals(new BigDecimal("15.99"), overview.activeMonthlyTotal());
    }

    @Test
    void detectingAgainUpdatesInsteadOfAddingAgain() {
        streamingFor(household, "15.99", "15.99", "15.99");
        service.detect(household);
        SubscriptionService.DetectResult again = service.detect(household);
        assertEquals(0, again.added());
        assertEquals(1, again.updated());
        assertEquals(1, service.overview(household).subscriptions().size());
    }

    @Test
    void aPriceIncreaseIsFlaggedOnceAndTheAmountIsUpdated() {
        streamingFor(household, "15.99", "15.99", "15.99", "17.99");
        assertEquals(1, service.detect(household).priceChanges());
        assertEquals(0, service.detect(household).priceChanges());
        assertEquals(new BigDecimal("17.99"), service.overview(household).subscriptions().get(0).expectedAmount());
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM anomaly_flags WHERE household_id = ? AND kind = 'PRICE_CHANGE'",
                Integer.class, household));
    }

    @Test
    void aChargeAfterCancellingIsFlagged() {
        streamingFor(household, "15.99", "15.99", "15.99", "15.99");
        service.detect(household);
        long id = service.overview(household).subscriptions().get(0).id();
        service.setStatus(household, id, "CANCELED", LocalDate.of(2026, 3, 20));
        SubscriptionService.DetectResult result = service.detect(household);
        assertEquals(1, result.chargesAfterCancel());
        assertEquals(0, service.detect(household).chargesAfterCancel());
        assertEquals("CANCELED", service.overview(household).subscriptions().get(0).status());
    }

    @Test
    void detectingKeepsAStatusTheUserSet() {
        streamingFor(household, "15.99", "15.99", "15.99");
        service.detect(household);
        long id = service.overview(household).subscriptions().get(0).id();
        service.setStatus(household, id, "UNKNOWN", null);
        service.detect(household);
        assertEquals("UNKNOWN", service.overview(household).subscriptions().get(0).status());
    }

    @Test
    void cancelledSubscriptionsAreLeftOutOfTheMonthlyTotal() {
        streamingFor(household, "10.00", "10.00", "10.00");
        service.detect(household);
        long id = service.overview(household).subscriptions().get(0).id();
        service.setStatus(household, id, "CANCELED", null);
        assertEquals(0, BigDecimal.ZERO.compareTo(service.overview(household).activeMonthlyTotal()));
    }

    @Test
    void anotherHouseholdCannotSeeOrChangeIt() {
        streamingFor(household, "15.99", "15.99", "15.99");
        service.detect(household);
        long id = service.overview(household).subscriptions().get(0).id();
        assertEquals(0, service.overview(otherHousehold).subscriptions().size());
        assertThrows(IllegalArgumentException.class, () -> service.setStatus(otherHousehold, id, "CANCELED", null));
    }

    @Test
    void anUnknownStatusIsRejected() {
        streamingFor(household, "15.99", "15.99", "15.99");
        service.detect(household);
        long id = service.overview(household).subscriptions().get(0).id();
        assertThrows(IllegalArgumentException.class, () -> service.setStatus(household, id, "PAUSED", null));
    }
}
