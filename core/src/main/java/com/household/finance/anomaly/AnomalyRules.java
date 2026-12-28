package com.household.finance.anomaly;

import com.household.finance.category.VendorNames;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The anomaly checks, as plain Java over a list of spending. No database and no clock: "recent" always means recent
 * relative to the newest transaction in the list, so the same data always gives the same answer.
 * Messages are built from amounts and dates only, never from vendor text.
 */
public final class AnomalyRules {

    /** Two equal charges this many days apart or less count as a possible double charge. */
    static final int DUPLICATE_WINDOW_DAYS = 3;
    /** Only charges in this many days before the newest transaction are checked for outliers. */
    static final int OUTLIER_LOOKBACK_DAYS = 90;
    /** A category needs this many other charges before "usual" means anything. */
    static final int OUTLIER_MIN_HISTORY = 8;
    static final BigDecimal OUTLIER_FACTOR = new BigDecimal("3");
    static final BigDecimal OUTLIER_HIGH_FACTOR = new BigDecimal("6");
    /** An outlier must also be at least this much above the usual amount, so small categories do not flag pennies. */
    static final BigDecimal OUTLIER_MIN_EXCESS = new BigDecimal("50");
    /** A vendor is "new" if its first charge is this recent... */
    static final int NEW_VENDOR_RECENT_DAYS = 30;
    /** ...and the household had at least this much history before that charge. */
    static final int NEW_VENDOR_MIN_HISTORY_DAYS = 180;

    public record Tx(long id, LocalDate postedOn, String vendor, BigDecimal amount, Long accountId, String category, String source) {}

    public record Found(String kind, String severity, String reason, long transactionId) {}

    private AnomalyRules() {}

    public static List<Found> all(List<Tx> spending) {
        List<Found> out = new ArrayList<>();
        out.addAll(duplicates(spending));
        out.addAll(outliers(spending));
        out.addAll(newVendors(spending));
        return out;
    }

    /** Same vendor, amount, account and source within a few days of each other: the later charge is flagged. */
    public static List<Found> duplicates(List<Tx> spending) {
        Map<String, List<Tx>> groups = new HashMap<>();
        for (Tx t : spending) {
            String name = VendorNames.normalize(t.vendor());
            if (name.isEmpty()) {
                continue;
            }
            groups.computeIfAbsent(name + "|" + t.amount().toPlainString() + "|" + t.accountId() + "|" + t.source(), k -> new ArrayList<>()).add(t);
        }
        List<Found> out = new ArrayList<>();
        for (List<Tx> group : groups.values()) {
            group.sort(Comparator.comparing(Tx::postedOn).thenComparingLong(Tx::id));
            for (int i = 1; i < group.size(); i++) {
                Tx earlier = group.get(i - 1);
                Tx later = group.get(i);
                if (ChronoUnit.DAYS.between(earlier.postedOn(), later.postedOn()) <= DUPLICATE_WINDOW_DAYS) {
                    out.add(new Found("DUPLICATE", "MEDIUM", "Another charge of " + later.amount().toPlainString()
                            + " from the same vendor and account was made on " + earlier.postedOn()
                            + ". Check that it was not charged twice.", later.id()));
                }
            }
        }
        return out;
    }

    /** A recent charge far above what is usual for its category. Needs enough history to define "usual". */
    public static List<Found> outliers(List<Tx> spending) {
        LocalDate newest = newest(spending);
        if (newest == null) {
            return List.of();
        }
        LocalDate since = newest.minusDays(OUTLIER_LOOKBACK_DAYS);
        Map<String, List<Tx>> byCategory = new HashMap<>();
        for (Tx t : spending) {
            if (t.category() != null) {
                byCategory.computeIfAbsent(t.category(), k -> new ArrayList<>()).add(t);
            }
        }
        List<Found> out = new ArrayList<>();
        for (List<Tx> group : byCategory.values()) {
            for (Tx t : group) {
                if (t.postedOn().isBefore(since)) {
                    continue;
                }
                List<BigDecimal> others = new ArrayList<>();
                for (Tx o : group) {
                    if (o.id() != t.id()) {
                        others.add(o.amount());
                    }
                }
                if (others.size() < OUTLIER_MIN_HISTORY) {
                    continue;
                }
                BigDecimal usual = median(others);
                if (usual.signum() > 0
                        && t.amount().compareTo(usual.multiply(OUTLIER_FACTOR)) > 0
                        && t.amount().subtract(usual).compareTo(OUTLIER_MIN_EXCESS) >= 0) {
                    String severity = t.amount().compareTo(usual.multiply(OUTLIER_HIGH_FACTOR)) > 0 ? "HIGH" : "MEDIUM";
                    out.add(new Found("OUTLIER", severity, "The amount " + t.amount().toPlainString()
                            + " is more than 3 times the usual " + usual.toPlainString() + " for this category.", t.id()));
                }
            }
        }
        return out;
    }

    /** A vendor whose first charge is recent, in a household with a long enough history that "new" means something. */
    public static List<Found> newVendors(List<Tx> spending) {
        LocalDate newest = newest(spending);
        if (newest == null) {
            return List.of();
        }
        LocalDate oldest = spending.stream().map(Tx::postedOn).min(Comparator.naturalOrder()).get();
        Map<String, Tx> first = new HashMap<>();
        for (Tx t : spending) {
            String name = VendorNames.normalize(t.vendor());
            if (name.isEmpty()) {
                continue;
            }
            Tx known = first.get(name);
            if (known == null || t.postedOn().isBefore(known.postedOn())
                    || (t.postedOn().equals(known.postedOn()) && t.id() < known.id())) {
                first.put(name, t);
            }
        }
        List<Found> out = new ArrayList<>();
        for (Tx t : first.values()) {
            long history = ChronoUnit.DAYS.between(oldest, t.postedOn());
            long age = ChronoUnit.DAYS.between(t.postedOn(), newest);
            if (history >= NEW_VENDOR_MIN_HISTORY_DAYS && age <= NEW_VENDOR_RECENT_DAYS) {
                out.add(new Found("NEW_VENDOR", "LOW", "First charge from this vendor on " + t.postedOn()
                        + ", after " + history + " days of earlier spending.", t.id()));
            }
        }
        return out;
    }

    private static LocalDate newest(List<Tx> spending) {
        return spending.stream().map(Tx::postedOn).max(Comparator.naturalOrder()).orElse(null);
    }

    static BigDecimal median(List<BigDecimal> values) {
        List<BigDecimal> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int n = sorted.size();
        if (n % 2 == 1) {
            return sorted.get(n / 2);
        }
        return sorted.get(n / 2 - 1).add(sorted.get(n / 2)).divide(new BigDecimal("2"), 2, RoundingMode.HALF_UP);
    }
}
