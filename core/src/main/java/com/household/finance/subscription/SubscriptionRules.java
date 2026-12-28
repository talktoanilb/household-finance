package com.household.finance.subscription;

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
 * Finds recurring charges in a list of spending. Plain Java: no database and no clock.
 * A vendor counts as a subscription only when its charges arrive on a steady rhythm (weekly, monthly or yearly)
 * and cost about the same each time. A bill whose amount changes a lot from month to month (power, water) is
 * not a subscription and is left out. Messages are built from amounts and dates only.
 */
public final class SubscriptionRules {

    /** Charges this close to the previous kept charge are treated as repeats, not as a new period. */
    static final int REPEAT_WINDOW_DAYS = 3;
    static final double MIN_REGULAR_SHARE = 0.75;
    static final double MIN_STABLE_SHARE = 0.66;
    static final BigDecimal MIN_CHANGE = new BigDecimal("1.00");
    static final BigDecimal MIN_CHANGE_SHARE = new BigDecimal("0.03");

    public record Tx(long id, LocalDate postedOn, String vendor, BigDecimal amount, Long accountId) {}

    public record PriceChange(long transactionId, BigDecimal from, BigDecimal to, LocalDate on) {}

    public record Detected(String vendorKey, String vendor, String cadence, BigDecimal expectedAmount,
                           LocalDate lastChargeOn, LocalDate nextRenewalOn, Long accountId,
                           List<PriceChange> priceChanges) {}

    private record Cadence(String name, int minCharges, long minDays, long maxDays, double amountTolerance) {}

    private static final List<Cadence> CADENCES = List.of(
            new Cadence("WEEKLY", 4, 5, 9, 0.10),
            new Cadence("MONTHLY", 3, 25, 36, 0.10),
            new Cadence("ANNUAL", 2, 350, 380, 0.25));

    private SubscriptionRules() {}

    public static List<Detected> detect(List<Tx> spending) {
        Map<String, List<Tx>> byVendor = new HashMap<>();
        for (Tx t : spending) {
            String key = VendorNames.normalize(t.vendor());
            if (!key.isEmpty()) {
                byVendor.computeIfAbsent(key, k -> new ArrayList<>()).add(t);
            }
        }
        List<Detected> out = new ArrayList<>();
        for (Map.Entry<String, List<Tx>> e : byVendor.entrySet()) {
            Detected d = detectOne(e.getKey(), e.getValue());
            if (d != null) {
                out.add(d);
            }
        }
        out.sort(Comparator.comparing(Detected::vendorKey));
        return out;
    }

    private static Detected detectOne(String key, List<Tx> charges) {
        charges.sort(Comparator.comparing(Tx::postedOn).thenComparingLong(Tx::id));
        List<Tx> kept = new ArrayList<>();
        for (Tx t : charges) {
            if (kept.isEmpty() || ChronoUnit.DAYS.between(kept.get(kept.size() - 1).postedOn(), t.postedOn()) > REPEAT_WINDOW_DAYS) {
                kept.add(t);
            }
        }
        if (kept.size() < 2) {
            return null;
        }
        List<Long> gaps = new ArrayList<>();
        for (int i = 1; i < kept.size(); i++) {
            gaps.add(ChronoUnit.DAYS.between(kept.get(i - 1).postedOn(), kept.get(i).postedOn()));
        }
        long middle = medianLong(gaps);
        Cadence cadence = null;
        for (Cadence c : CADENCES) {
            if (middle >= c.minDays() && middle <= c.maxDays()) {
                cadence = c;
            }
        }
        if (cadence == null || kept.size() < cadence.minCharges()) {
            return null;
        }
        final Cadence chosen = cadence;
        long regular = gaps.stream().filter(g -> g >= chosen.minDays() && g <= chosen.maxDays()).count();
        if ((double) regular / gaps.size() < MIN_REGULAR_SHARE) {
            return null;
        }
        List<BigDecimal> amounts = new ArrayList<>();
        kept.forEach(t -> amounts.add(t.amount()));
        BigDecimal typical = medianAmount(amounts);
        if (typical.signum() <= 0) {
            return null;
        }
        // Stable means: each charge is close to the one before it. One price rise is a single unstable step,
        // while a bill that jumps around month to month fails most steps.
        long stable = 0;
        for (int i = 1; i < amounts.size(); i++) {
            BigDecimal before = amounts.get(i - 1);
            BigDecimal tolerance = before.multiply(BigDecimal.valueOf(chosen.amountTolerance()));
            if (amounts.get(i).subtract(before).abs().compareTo(tolerance) <= 0) {
                stable++;
            }
        }
        if ((double) stable / (amounts.size() - 1) < MIN_STABLE_SHARE) {
            return null;
        }
        Tx latest = kept.get(kept.size() - 1);
        List<PriceChange> changes = new ArrayList<>();
        for (int i = 1; i < kept.size(); i++) {
            BigDecimal from = kept.get(i - 1).amount();
            BigDecimal to = kept.get(i).amount();
            BigDecimal diff = to.subtract(from).abs();
            if (from.signum() > 0 && diff.compareTo(MIN_CHANGE) >= 0
                    && diff.compareTo(from.multiply(MIN_CHANGE_SHARE)) >= 0) {
                changes.add(new PriceChange(kept.get(i).id(), from, to, kept.get(i).postedOn()));
            }
        }
        return new Detected(key, latest.vendor(), chosen.name(), latest.amount(), latest.postedOn(),
                next(latest.postedOn(), chosen.name()), latest.accountId(), changes);
    }

    static LocalDate next(LocalDate last, String cadence) {
        return switch (cadence) {
            case "WEEKLY" -> last.plusDays(7);
            case "ANNUAL" -> last.plusYears(1);
            default -> last.plusMonths(1);
        };
    }

    /** What a subscription costs per month, whatever its cadence. */
    public static BigDecimal monthlyCost(BigDecimal amount, String cadence) {
        return switch (cadence) {
            case "WEEKLY" -> amount.multiply(new BigDecimal("52")).divide(new BigDecimal("12"), 2, RoundingMode.HALF_UP);
            case "ANNUAL" -> amount.divide(new BigDecimal("12"), 2, RoundingMode.HALF_UP);
            default -> amount.setScale(2, RoundingMode.HALF_UP);
        };
    }

    private static long medianLong(List<Long> values) {
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    private static BigDecimal medianAmount(List<BigDecimal> values) {
        List<BigDecimal> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2)
                : sorted.get(n / 2 - 1).add(sorted.get(n / 2)).divide(new BigDecimal("2"), 2, RoundingMode.HALF_UP);
    }
}
