package com.household.finance.category;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Built-in vendor keywords, kept short on purpose. Only vendors that are almost always one kind of spending are here;
 * anything ambiguous (Walmart, Costco, Target, Amazon) is left out so the app asks instead of guessing.
 * Keywords are normalized (see {@link VendorNames}) and match whole words. The longest matching keyword wins,
 * so "uber eats" (dining) beats "uber" (transport).
 */
final class StarterRules {

    static final Map<String, String> KEYWORDS = new LinkedHashMap<>();

    private static void add(String category, String... keywords) {
        for (String keyword : keywords) {
            KEYWORDS.put(keyword, category);
        }
    }

    static {
        add("groceries", "kroger", "aldi", "safeway", "publix", "heb", "whole foods", "trader joes", "tom thumb",
                "sprouts", "albertsons", "wegmans", "grocery");
        add("health", "cvs", "walgreens", "pharmacy", "urgent care", "dental", "dentist", "clinic", "hospital",
                "labcorp", "quest diagnostics", "medical");
        add("utilities", "verizon", "at t", "t mobile", "comcast", "xfinity", "spectrum", "txu", "reliant", "oncor",
                "atmos energy", "centerpoint", "electric", "water utilities");
        add("insurance", "geico", "progressive", "state farm", "allstate", "insurance");
        add("subscriptions", "netflix", "spotify", "hulu", "disney plus", "youtube premium", "hbo", "paramount",
                "openai", "audible", "amazon prime", "apple com bill");
        add("transport", "shell", "exxon", "chevron", "quiktrip", "racetrac", "uber", "lyft", "ntta", "txtag");
        add("dining", "mcdonalds", "starbucks", "chipotle", "chick fil a", "taco bell", "whataburger", "doordash",
                "uber eats", "grubhub", "panera", "pizza", "restaurant", "cafe", "grill");
        add("entertainment", "amc", "regal", "cinemark", "ticketmaster");
        add("home", "home depot", "lowes", "ace hardware", "ikea");
    }

    private StarterRules() {}
}
