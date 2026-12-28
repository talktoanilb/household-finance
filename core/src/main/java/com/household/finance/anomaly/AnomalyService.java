package com.household.finance.anomaly;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds odd spending and keeps a list of flags for the user to review. The checks live in {@link AnomalyRules};
 * this class only reads spending, stores new flags and lets the user dismiss them. Running detection again never
 * creates the same flag twice, and a dismissed flag does not come back. Everything is scoped by household.
 */
@Service
public class AnomalyService {

    public record DetectResult(int duplicates, int outliers, int newVendors) {}

    public record Flag(long id, String kind, String severity, String reason, long transactionId,
                       LocalDate postedOn, String vendor, BigDecimal amount) {}

    private final JdbcTemplate jdbc;

    public AnomalyService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public DetectResult detect(long householdId) {
        List<AnomalyRules.Tx> spending = jdbc.query("""
                SELECT id, posted_on, vendor, amount, account_id, category_code, source
                FROM transactions WHERE household_id = ? AND direction = 'EXPENSE' AND matched_to_id IS NULL
                """, (rs, n) -> new AnomalyRules.Tx(rs.getLong("id"), rs.getDate("posted_on").toLocalDate(),
                rs.getString("vendor"), rs.getBigDecimal("amount"),
                rs.getObject("account_id") == null ? null : rs.getLong("account_id"),
                rs.getString("category_code"), rs.getString("source")), householdId);
        int duplicates = 0;
        int outliers = 0;
        int newVendors = 0;
        for (AnomalyRules.Found f : AnomalyRules.all(spending)) {
            int added = jdbc.update("""
                    INSERT INTO anomaly_flags (household_id, kind, severity, reason, transaction_id)
                    VALUES (?, ?, ?, ?, ?)
                    ON CONFLICT (household_id, kind, transaction_id) WHERE transaction_id IS NOT NULL DO NOTHING
                    """, householdId, f.kind(), f.severity(), f.reason(), f.transactionId());
            if (added > 0) {
                switch (f.kind()) {
                    case "DUPLICATE" -> duplicates++;
                    case "OUTLIER" -> outliers++;
                    default -> newVendors++;
                }
            }
        }
        return new DetectResult(duplicates, outliers, newVendors);
    }

    /** Flags still waiting for a look, most serious first. */
    public List<Flag> open(long householdId) {
        return jdbc.query("""
                SELECT f.id, f.kind, f.severity, f.reason, f.transaction_id, t.posted_on, t.vendor, t.amount
                FROM anomaly_flags f JOIN transactions t ON t.id = f.transaction_id
                WHERE f.household_id = ? AND f.reviewed_at IS NULL
                ORDER BY CASE f.severity WHEN 'HIGH' THEN 0 WHEN 'MEDIUM' THEN 1 ELSE 2 END, t.posted_on DESC, f.id
                """, (rs, n) -> new Flag(rs.getLong("id"), rs.getString("kind"), rs.getString("severity"),
                rs.getString("reason"), rs.getLong("transaction_id"), rs.getDate("posted_on").toLocalDate(),
                rs.getString("vendor"), rs.getBigDecimal("amount")), householdId);
    }

    @Transactional
    public void dismiss(long householdId, long flagId, long userId) {
        int changed = jdbc.update("""
                UPDATE anomaly_flags SET reviewed_at = now(), reviewed_by_user_id = ?
                WHERE id = ? AND household_id = ? AND reviewed_at IS NULL
                """, userId, flagId, householdId);
        if (changed == 0) {
            throw new IllegalArgumentException("That flag was not found or is already dismissed.");
        }
    }
}
