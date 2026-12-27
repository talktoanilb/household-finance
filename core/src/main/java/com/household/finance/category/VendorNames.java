package com.household.finance.category;

import java.util.Locale;

/**
 * Turns the text a bank or receipt prints for a vendor into a plain, comparable name:
 * "WALMART SUPERCENTER #1234" and "Walmart Supercenter" both become "walmart supercenter".
 * Lower case, letters and digits only, and any word containing a digit (store numbers, reference codes) is dropped.
 */
public final class VendorNames {

    private VendorNames() {}

    public static String normalize(String vendor) {
        if (vendor == null) {
            return "";
        }
        // "McDonald's" must stay one word, so apostrophes vanish instead of splitting it.
        String cleaned = vendor.toLowerCase(Locale.ROOT).replace("'", "").replace("\u2019", "");
        StringBuilder out = new StringBuilder();
        for (String word : cleaned.replaceAll("[^a-z0-9]+", " ").trim().split(" ")) {
            if (word.isEmpty() || word.chars().anyMatch(Character::isDigit)) {
                continue;
            }
            if (out.length() > 0) {
                out.append(' ');
            }
            out.append(word);
        }
        return out.toString();
    }

    /** True when {@code keyword} appears in {@code normalizedVendor} as whole words ("cvs" matches "cvs pharmacy", not "cvsx"). */
    public static boolean containsWords(String normalizedVendor, String keyword) {
        return !keyword.isEmpty() && (" " + normalizedVendor + " ").contains(" " + keyword + " ");
    }
}
