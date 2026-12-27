package com.household.finance.category;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** All vendor names here are synthetic. */
class VendorNamesTest {

    @Test
    void storeNumbersAndPunctuationAreDropped() {
        assertEquals("test market supercenter", VendorNames.normalize("TEST MARKET SUPERCENTER #1234"));
        assertEquals("test pharmacy", VendorNames.normalize("TEST/PHARMACY 05123"));
    }

    @Test
    void anApostropheDoesNotSplitAWord() {
        assertEquals("mcdonalds", VendorNames.normalize("McDonald's #77"));
    }

    @Test
    void nullAndBlankGiveAnEmptyName() {
        assertEquals("", VendorNames.normalize(null));
        assertEquals("", VendorNames.normalize("  #123  "));
    }

    @Test
    void keywordsMatchWholeWordsOnly() {
        assertTrue(VendorNames.containsWords("cvs pharmacy", "cvs"));
        assertTrue(VendorNames.containsWords("the home depot", "home depot"));
        assertFalse(VendorNames.containsWords("cvsx", "cvs"));
        assertFalse(VendorNames.containsWords("scvs", "cvs"));
    }
}
