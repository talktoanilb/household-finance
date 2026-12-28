package com.household.finance.match;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Proposes, lists and records receipt-to-bank-line pairings. A proposal changes nothing about the spending until the
 * user confirms it. Confirming points the receipt at the bank line (so spending checks skip the receipt) and gives the
 * bank line the receipt's category when it has none. Rejecting a proposal, or undoing a confirmed one, is remembered so
 * the same pair is never proposed again. Everything is scoped by household.
 */
@Service
public class MatchService {

    public record ProposeResult(int proposed) {}

    public record Side(long transactionId, LocalDate postedOn, String vendor, BigDecimal amount, String source) {}

    public record Match(long id, String status, String reason, Side receipt, Side statement) {}

    private final JdbcTemplate jdbc;

    public MatchService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public ProposeResult propose(long householdId) {
        List<MatchRules.Tx> receipts = jdbc.query("""
                SELECT id, posted_on, vendor, amount FROM transactions
                WHERE household_id = ? AND direction = 'EXPENSE' AND source IN ('PHOTO', 'MANUAL') AND matched_to_id IS NULL
                  AND id NOT IN (SELECT receipt_transaction_id FROM transaction_matches
                                 WHERE household_id = ? AND status IN ('PROPOSED', 'CONFIRMED'))
                """, (rs, n) -> new MatchRules.Tx(rs.getLong("id"), rs.getDate("posted_on").toLocalDate(),
                rs.getString("vendor"), rs.getBigDecimal("amount")), householdId, householdId);
        List<MatchRules.Tx> lines = jdbc.query("""
                SELECT id, posted_on, vendor, amount FROM transactions
                WHERE household_id = ? AND direction = 'EXPENSE' AND source = 'STATEMENT'
                  AND id NOT IN (SELECT statement_transaction_id FROM transaction_matches
                                 WHERE household_id = ? AND status IN ('PROPOSED', 'CONFIRMED'))
                """, (rs, n) -> new MatchRules.Tx(rs.getLong("id"), rs.getDate("posted_on").toLocalDate(),
                rs.getString("vendor"), rs.getBigDecimal("amount")), householdId, householdId);
        Set<String> turnedDown = new HashSet<>(jdbc.query("""
                SELECT receipt_transaction_id || '-' || statement_transaction_id FROM transaction_matches
                WHERE household_id = ? AND status = 'REJECTED'
                """, (rs, n) -> rs.getString(1), householdId));
        int proposed = 0;
        for (MatchRules.Pair p : MatchRules.propose(receipts, lines)) {
            if (turnedDown.contains(p.receiptId() + "-" + p.statementId())) {
                continue;
            }
            proposed += jdbc.update("""
                    INSERT INTO transaction_matches (household_id, receipt_transaction_id, statement_transaction_id, reason)
                    VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING
                    """, householdId, p.receiptId(), p.statementId(), p.reason());
        }
        return new ProposeResult(proposed);
    }

    public List<Match> open(long householdId) {
        return jdbc.query("""
                SELECT m.id, m.status, m.reason,
                       r.id AS r_id, r.posted_on AS r_date, r.vendor AS r_vendor, r.amount AS r_amount, r.source AS r_source,
                       s.id AS s_id, s.posted_on AS s_date, s.vendor AS s_vendor, s.amount AS s_amount, s.source AS s_source
                FROM transaction_matches m
                JOIN transactions r ON r.id = m.receipt_transaction_id
                JOIN transactions s ON s.id = m.statement_transaction_id
                WHERE m.household_id = ? AND m.status = 'PROPOSED'
                ORDER BY r.posted_on, m.id
                """, (rs, n) -> new Match(rs.getLong("id"), rs.getString("status"), rs.getString("reason"),
                new Side(rs.getLong("r_id"), rs.getDate("r_date").toLocalDate(), rs.getString("r_vendor"),
                        rs.getBigDecimal("r_amount"), rs.getString("r_source")),
                new Side(rs.getLong("s_id"), rs.getDate("s_date").toLocalDate(), rs.getString("s_vendor"),
                        rs.getBigDecimal("s_amount"), rs.getString("s_source"))), householdId);
    }

    @Transactional
    public void confirm(long householdId, long matchId, long userId) {
        var row = jdbc.queryForList("""
                SELECT receipt_transaction_id, statement_transaction_id FROM transaction_matches
                WHERE id = ? AND household_id = ? AND status = 'PROPOSED' FOR UPDATE
                """, matchId, householdId);
        if (row.isEmpty()) {
            throw new IllegalArgumentException("That match was not found or is already decided.");
        }
        long receipt = ((Number) row.get(0).get("receipt_transaction_id")).longValue();
        long statement = ((Number) row.get(0).get("statement_transaction_id")).longValue();
        jdbc.update("UPDATE transaction_matches SET status = 'CONFIRMED', decided_at = now(), decided_by_user_id = ? WHERE id = ?",
                userId, matchId);
        jdbc.update("UPDATE transactions SET matched_to_id = ? WHERE id = ? AND household_id = ?", statement, receipt, householdId);
        jdbc.update("""
                UPDATE transactions SET category_code = (SELECT category_code FROM transactions WHERE id = ?)
                WHERE id = ? AND household_id = ? AND category_code IS NULL
                """, receipt, statement, householdId);
    }

    /** Turns down a proposal, or undoes a confirmed pairing. Either way the pair is not proposed again. */
    @Transactional
    public void reject(long householdId, long matchId, long userId) {
        var row = jdbc.queryForList("""
                SELECT receipt_transaction_id FROM transaction_matches
                WHERE id = ? AND household_id = ? AND status IN ('PROPOSED', 'CONFIRMED') FOR UPDATE
                """, matchId, householdId);
        if (row.isEmpty()) {
            throw new IllegalArgumentException("That match was not found or is already turned down.");
        }
        long receipt = ((Number) row.get(0).get("receipt_transaction_id")).longValue();
        jdbc.update("UPDATE transaction_matches SET status = 'REJECTED', decided_at = now(), decided_by_user_id = ? WHERE id = ?",
                userId, matchId);
        jdbc.update("UPDATE transactions SET matched_to_id = NULL WHERE id = ? AND household_id = ?", receipt, householdId);
    }
}
