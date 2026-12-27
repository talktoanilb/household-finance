package com.household.finance.category;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Puts spending into categories without guessing. A vendor is categorized only when a rule matches: first what this
 * household taught the app, then the short built-in list. Anything else stays uncategorized and is shown as a
 * question for the user. A category the user already set is never changed by a rule. Everything is scoped by household.
 */
@Service
public class CategoryService {

    public record Suggestion(String categoryCode, String source) {}

    public record Uncategorized(long id, LocalDate postedOn, String vendor, BigDecimal amount, String suggestedCategory) {}

    public record ApplyResult(int categorized, int stillUncategorized) {}

    public record CorrectionResult(String categoryCode, String learnedKeyword, int alsoCategorized) {}

    private final JdbcTemplate jdbc;

    public CategoryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** The category a rule gives this vendor, or empty when none matches. The longest matching keyword wins; learned rules win over starter rules. */
    public Optional<Suggestion> suggest(long householdId, String vendor) {
        return suggest(learnedRules(householdId), vendor);
    }

    private Optional<Suggestion> suggest(Map<String, String> learned, String vendor) {
        String name = VendorNames.normalize(vendor);
        if (name.isEmpty()) {
            return Optional.empty();
        }
        Suggestion best = longest(learned, name, "LEARNED");
        return best != null ? Optional.of(best) : Optional.ofNullable(longest(StarterRules.KEYWORDS, name, "STARTER"));
    }

    private static Suggestion longest(Map<String, String> rules, String name, String source) {
        String bestKeyword = null;
        for (String keyword : rules.keySet()) {
            if (VendorNames.containsWords(name, keyword) && (bestKeyword == null || keyword.length() > bestKeyword.length())) {
                bestKeyword = keyword;
            }
        }
        return bestKeyword == null ? null : new Suggestion(rules.get(bestKeyword), source);
    }

    private Map<String, String> learnedRules(long householdId) {
        Map<String, String> rules = new java.util.LinkedHashMap<>();
        jdbc.query("SELECT keyword, category_code FROM category_rules WHERE household_id = ?",
                rs -> { rules.put(rs.getString(1), rs.getString(2)); }, householdId);
        return rules;
    }

    /** Spending with no category yet, each with the category a rule would give it (or null). */
    public List<Uncategorized> uncategorized(long householdId) {
        Map<String, String> learned = learnedRules(householdId);
        List<Uncategorized> out = new ArrayList<>();
        jdbc.query("""
                SELECT id, posted_on, vendor, amount FROM transactions
                WHERE household_id = ? AND category_code IS NULL AND direction = 'EXPENSE'
                ORDER BY posted_on DESC, id DESC
                """, rs -> {
            String vendor = rs.getString("vendor");
            out.add(new Uncategorized(rs.getLong("id"), rs.getDate("posted_on").toLocalDate(), vendor,
                    rs.getBigDecimal("amount"), suggest(learned, vendor).map(Suggestion::categoryCode).orElse(null)));
        }, householdId);
        return out;
    }

    /** Applies the rules to every uncategorized expense. Never touches one that already has a category. */
    @Transactional
    public ApplyResult applyRules(long householdId) {
        int done = 0;
        int left = 0;
        for (Uncategorized u : uncategorized(householdId)) {
            if (u.suggestedCategory() == null) {
                left++;
            } else {
                done += jdbc.update("UPDATE transactions SET category_code = ? WHERE id = ? AND household_id = ? AND category_code IS NULL",
                        u.suggestedCategory(), u.id(), householdId);
            }
        }
        return new ApplyResult(done, left);
    }

    /**
     * The user sets one transaction's category. The vendor name is remembered as a rule, and other uncategorized
     * spending from the same vendor gets the same category. Transactions that already have a category are left alone.
     */
    @Transactional
    public CorrectionResult correct(long householdId, long transactionId, String categoryCode) {
        if (categoryCode == null || categoryCode.isBlank()) {
            throw new IllegalArgumentException("Choose a category.");
        }
        Integer known = jdbc.queryForObject("SELECT count(*) FROM categories WHERE code = ?", Integer.class, categoryCode);
        if (known == null || known == 0) {
            throw new IllegalArgumentException("That category does not exist.");
        }
        List<String> vendors = jdbc.queryForList("SELECT vendor FROM transactions WHERE id = ? AND household_id = ?",
                String.class, transactionId, householdId);
        if (vendors.isEmpty()) {
            throw new IllegalArgumentException("That transaction was not found.");
        }
        jdbc.update("UPDATE transactions SET category_code = ? WHERE id = ? AND household_id = ?", categoryCode, transactionId, householdId);
        String keyword = VendorNames.normalize(vendors.get(0));
        if (keyword.length() < 2 || keyword.length() > 60) {
            return new CorrectionResult(categoryCode, null, 0);
        }
        jdbc.update("""
                INSERT INTO category_rules (household_id, keyword, category_code) VALUES (?, ?, ?)
                ON CONFLICT (household_id, keyword) DO UPDATE SET category_code = EXCLUDED.category_code
                """, householdId, keyword, categoryCode);
        return new CorrectionResult(categoryCode, keyword, applyRules(householdId).categorized());
    }
}
