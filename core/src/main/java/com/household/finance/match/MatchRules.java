package com.household.finance.match;

import com.household.finance.category.VendorNames;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Pairs receipts (photos, manual entries) with the bank line for the same purchase. Plain Java, no database.
 * A pair needs the exact same amount, a bank date from 1 day before to 7 days after the receipt date, and vendor names
 * that agree. Each receipt and each bank line is used at most once; the closest pairs are chosen first.
 * Nothing here decides anything: the results are proposals the user confirms.
 */
public final class MatchRules {

    static final int DAYS_BEFORE = 1;
    static final int DAYS_AFTER = 7;

    public record Tx(long id, LocalDate postedOn, String vendor, BigDecimal amount) {}

    public record Pair(long receiptId, long statementId, String reason) {}

    private record Candidate(Tx receipt, Tx statement, boolean sameName, long dayGap) {}

    private MatchRules() {}

    public static List<Pair> propose(List<Tx> receipts, List<Tx> statementLines) {
        List<Candidate> candidates = new ArrayList<>();
        for (Tx r : receipts) {
            for (Tx s : statementLines) {
                if (r.amount().compareTo(s.amount()) != 0) {
                    continue;
                }
                long gap = ChronoUnit.DAYS.between(r.postedOn(), s.postedOn());
                if (gap < -DAYS_BEFORE || gap > DAYS_AFTER) {
                    continue;
                }
                if (!vendorsAgree(r.vendor(), s.vendor())) {
                    continue;
                }
                candidates.add(new Candidate(r, s, VendorNames.normalize(r.vendor()).equals(VendorNames.normalize(s.vendor())), Math.abs(gap)));
            }
        }
        candidates.sort(Comparator.comparing((Candidate c) -> !c.sameName())
                .thenComparingLong(Candidate::dayGap)
                .thenComparingLong(c -> c.receipt().id())
                .thenComparingLong(c -> c.statement().id()));
        Set<Long> usedReceipts = new HashSet<>();
        Set<Long> usedLines = new HashSet<>();
        List<Pair> out = new ArrayList<>();
        for (Candidate c : candidates) {
            if (usedReceipts.contains(c.receipt().id()) || usedLines.contains(c.statement().id())) {
                continue;
            }
            usedReceipts.add(c.receipt().id());
            usedLines.add(c.statement().id());
            out.add(new Pair(c.receipt().id(), c.statement().id(), "Same amount " + c.receipt().amount().toPlainString()
                    + ", receipt dated " + c.receipt().postedOn() + ", bank line dated " + c.statement().postedOn() + "."));
        }
        return out;
    }

    /**
     * Names agree when they are equal, when they share a whole word of 3 or more letters, or when one is the start of
     * the other once spaces are removed ("walmart" and "wal mart supercenter").
     */
    static boolean vendorsAgree(String a, String b) {
        String na = VendorNames.normalize(a);
        String nb = VendorNames.normalize(b);
        if (na.isEmpty() || nb.isEmpty()) {
            return false;
        }
        if (na.equals(nb)) {
            return true;
        }
        Set<String> wordsA = new HashSet<>(List.of(na.split(" ")));
        for (String w : nb.split(" ")) {
            if (w.length() >= 3 && wordsA.contains(w)) {
                return true;
            }
        }
        String ca = na.replace(" ", "");
        String cb = nb.replace(" ", "");
        String shorter = ca.length() <= cb.length() ? ca : cb;
        String longer = ca.length() <= cb.length() ? cb : ca;
        return shorter.length() >= 4 && longer.startsWith(shorter);
    }
}
