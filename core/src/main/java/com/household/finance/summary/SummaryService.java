package com.household.finance.summary;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Where a month's money went. Each purchase is counted once: a receipt that was matched to its bank line is left out
 * (the bank line counts), and card payments and transfers are not spending at all. Spending with no category is
 * shown as its own row, not hidden. Everything is scoped by household; the month defaults to the newest month that
 * has any spending or income, not to today's date.
 */
@Service
public class SummaryService {

    public record CategoryTotal(String code, String label, BigDecimal total) {}

    public record Summary(String month, List<String> months, BigDecimal spent, BigDecimal income,
                          BigDecimal previousMonthSpent, List<CategoryTotal> categories) {}

    private final JdbcTemplate jdbc;

    public SummaryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Months that have spending or income, newest first, as "2026-12". */
    public List<String> months(long householdId) {
        return jdbc.query("""
                SELECT DISTINCT to_char(posted_on, 'YYYY-MM') AS m FROM transactions
                WHERE household_id = ? AND direction IN ('EXPENSE', 'INCOME') AND matched_to_id IS NULL
                ORDER BY m DESC
                """, (rs, n) -> rs.getString("m"), householdId);
    }

    public Summary summary(long householdId, String month) {
        List<String> months = months(householdId);
        YearMonth ym;
        if (month == null || month.isBlank()) {
            if (months.isEmpty()) {
                return new Summary(null, months, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, List.of());
            }
            ym = YearMonth.parse(months.get(0));
        } else {
            try {
                ym = YearMonth.parse(month.trim());
            } catch (DateTimeException e) {
                throw new IllegalArgumentException("The month must look like 2026-12.");
            }
        }
        LocalDate from = ym.atDay(1);
        LocalDate to = ym.plusMonths(1).atDay(1);
        List<CategoryTotal> categories = jdbc.query("""
                SELECT t.category_code, COALESCE(c.label, 'No category yet') AS label, sum(t.amount) AS total
                FROM transactions t LEFT JOIN categories c ON c.code = t.category_code
                WHERE t.household_id = ? AND t.direction = 'EXPENSE' AND t.matched_to_id IS NULL
                  AND t.posted_on >= ? AND t.posted_on < ?
                GROUP BY t.category_code, c.label ORDER BY total DESC, label
                """, (rs, n) -> new CategoryTotal(rs.getString("category_code"), rs.getString("label"),
                rs.getBigDecimal("total")), householdId, from, to);
        BigDecimal spent = categories.stream().map(CategoryTotal::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal income = jdbc.queryForObject("""
                SELECT COALESCE(sum(amount), 0) FROM transactions
                WHERE household_id = ? AND direction = 'INCOME' AND matched_to_id IS NULL
                  AND posted_on >= ? AND posted_on < ?
                """, BigDecimal.class, householdId, from, to);
        BigDecimal previous = jdbc.queryForObject("""
                SELECT COALESCE(sum(amount), 0) FROM transactions
                WHERE household_id = ? AND direction = 'EXPENSE' AND matched_to_id IS NULL
                  AND posted_on >= ? AND posted_on < ?
                """, BigDecimal.class, householdId, ym.minusMonths(1).atDay(1), from);
        return new Summary(ym.toString(), months, spent, income, previous, categories);
    }
}
