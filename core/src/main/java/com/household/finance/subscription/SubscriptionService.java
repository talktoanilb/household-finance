package com.household.finance.subscription;

import com.household.finance.category.VendorNames;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Keeps the household's list of subscriptions. Detection (see {@link SubscriptionRules}) can be run any time: it adds
 * newly found subscriptions, refreshes the amount and next renewal of known ones, and never changes a status the user
 * set. A price change, or a charge after the user said they cancelled, becomes a flag for the user to review.
 * Everything is scoped by household.
 */
@Service
public class SubscriptionService {

    static final Set<String> STATUSES = Set.of("ACTIVE", "CANCEL_REQUESTED", "CANCELED", "UNKNOWN");

    public record DetectResult(int added, int updated, int priceChanges, int chargesAfterCancel) {}

    public record Subscription(long id, String vendor, BigDecimal expectedAmount, String cadence, BigDecimal monthlyCost,
                               LocalDate lastChargeOn, LocalDate nextRenewalOn, String status, LocalDate canceledOn) {}

    public record Overview(List<Subscription> subscriptions, BigDecimal activeMonthlyTotal) {}

    private final JdbcTemplate jdbc;

    public SubscriptionService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public DetectResult detect(long householdId) {
        List<SubscriptionRules.Tx> spending = jdbc.query("""
                SELECT id, posted_on, vendor, amount, account_id FROM transactions
                WHERE household_id = ? AND direction = 'EXPENSE' AND matched_to_id IS NULL
                """, (rs, n) -> new SubscriptionRules.Tx(rs.getLong("id"), rs.getDate("posted_on").toLocalDate(),
                rs.getString("vendor"), rs.getBigDecimal("amount"),
                rs.getObject("account_id") == null ? null : rs.getLong("account_id")), householdId);
        int added = 0;
        int updated = 0;
        int priceChanges = 0;
        for (SubscriptionRules.Detected d : SubscriptionRules.detect(spending)) {
            var upsert = jdbc.queryForMap("""
                    INSERT INTO subscriptions (household_id, vendor, expected_amount, cadence, account_id, next_renewal_on,
                                               last_charge_on, vendor_key)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (household_id, vendor_key) WHERE vendor_key IS NOT NULL DO UPDATE SET
                        vendor = EXCLUDED.vendor, expected_amount = EXCLUDED.expected_amount, cadence = EXCLUDED.cadence,
                        account_id = EXCLUDED.account_id, next_renewal_on = EXCLUDED.next_renewal_on,
                        last_charge_on = EXCLUDED.last_charge_on
                    RETURNING id, (xmax = 0) AS inserted
                    """, householdId, d.vendor(), d.expectedAmount(), d.cadence(), d.accountId(), d.nextRenewalOn(),
                    d.lastChargeOn(), d.vendorKey());
            long subscriptionId = ((Number) upsert.get("id")).longValue();
            if (Boolean.TRUE.equals(upsert.get("inserted"))) {
                added++;
            } else {
                updated++;
            }
            for (SubscriptionRules.PriceChange c : d.priceChanges()) {
                priceChanges += jdbc.update("""
                        INSERT INTO anomaly_flags (household_id, kind, severity, reason, transaction_id, subscription_id)
                        VALUES (?, 'PRICE_CHANGE', 'MEDIUM', ?, ?, ?)
                        ON CONFLICT (household_id, kind, transaction_id) WHERE transaction_id IS NOT NULL DO NOTHING
                        """, householdId, "The charge changed from " + c.from().toPlainString() + " to "
                                + c.to().toPlainString() + " on " + c.on() + ".", c.transactionId(), subscriptionId);
            }
        }
        return new DetectResult(added, updated, priceChanges, flagChargesAfterCancel(householdId, spending));
    }

    private int flagChargesAfterCancel(long householdId, List<SubscriptionRules.Tx> spending) {
        record Canceled(long id, String key, LocalDate on) {}
        List<Canceled> canceled = jdbc.query("""
                SELECT id, vendor_key, canceled_on FROM subscriptions
                WHERE household_id = ? AND canceled_on IS NOT NULL AND vendor_key IS NOT NULL
                """, (rs, n) -> new Canceled(rs.getLong("id"), rs.getString("vendor_key"), rs.getDate("canceled_on").toLocalDate()),
                householdId);
        int flagged = 0;
        for (Canceled c : canceled) {
            for (SubscriptionRules.Tx t : spending) {
                if (t.postedOn().isAfter(c.on()) && VendorNames.normalize(t.vendor()).equals(c.key())) {
                    flagged += jdbc.update("""
                            INSERT INTO anomaly_flags (household_id, kind, severity, reason, transaction_id, subscription_id)
                            VALUES (?, 'ORPHANED_AUTOPAY', 'HIGH', ?, ?, ?)
                            ON CONFLICT (household_id, kind, transaction_id) WHERE transaction_id IS NOT NULL DO NOTHING
                            """, householdId, "A charge of " + t.amount().toPlainString() + " was made on " + t.postedOn()
                                    + ", after the subscription was marked cancelled on " + c.on() + ".", t.id(), c.id());
                }
            }
        }
        return flagged;
    }

    public Overview overview(long householdId) {
        List<Subscription> list = jdbc.query("""
                SELECT id, vendor, expected_amount, cadence, last_charge_on, next_renewal_on, status, canceled_on
                FROM subscriptions WHERE household_id = ?
                ORDER BY CASE status WHEN 'ACTIVE' THEN 0 WHEN 'CANCEL_REQUESTED' THEN 1 ELSE 2 END, vendor
                """, (rs, n) -> {
            BigDecimal amount = rs.getBigDecimal("expected_amount");
            String cadence = rs.getString("cadence");
            return new Subscription(rs.getLong("id"), rs.getString("vendor"), amount, cadence,
                    SubscriptionRules.monthlyCost(amount, cadence),
                    rs.getDate("last_charge_on") == null ? null : rs.getDate("last_charge_on").toLocalDate(),
                    rs.getDate("next_renewal_on") == null ? null : rs.getDate("next_renewal_on").toLocalDate(),
                    rs.getString("status"),
                    rs.getDate("canceled_on") == null ? null : rs.getDate("canceled_on").toLocalDate());
        }, householdId);
        BigDecimal total = list.stream().filter(s -> "ACTIVE".equals(s.status()))
                .map(Subscription::monthlyCost).reduce(BigDecimal.ZERO, BigDecimal::add);
        return new Overview(list, total);
    }

    /** The user says what happened to a subscription. CANCEL_REQUESTED and CANCELED remember the date. */
    @Transactional
    public void setStatus(long householdId, long id, String status, LocalDate canceledOn) {
        if (status == null || !STATUSES.contains(status)) {
            throw new IllegalArgumentException("Status must be ACTIVE, CANCEL_REQUESTED, CANCELED or UNKNOWN.");
        }
        boolean cancelling = status.equals("CANCEL_REQUESTED") || status.equals("CANCELED");
        LocalDate date = cancelling ? (canceledOn == null ? LocalDate.now() : canceledOn) : null;
        int changed = jdbc.update("UPDATE subscriptions SET status = ?, canceled_on = ? WHERE id = ? AND household_id = ?",
                status, date, id, householdId);
        if (changed == 0) {
            throw new IllegalArgumentException("That subscription was not found.");
        }
    }
}
