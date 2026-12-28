package com.household.finance.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Pure tests, no database. */
class PasswordHasherTest {

    @Test
    void theRightPasswordVerifies() {
        String stored = PasswordHasher.hash("correct horse battery");
        assertTrue(PasswordHasher.verify("correct horse battery", stored));
    }

    @Test
    void aWrongPasswordDoesNotVerify() {
        String stored = PasswordHasher.hash("correct horse battery");
        assertTrue(!PasswordHasher.verify("correct horse batterz", stored));
        assertTrue(!PasswordHasher.verify("", stored));
        assertTrue(!PasswordHasher.verify(null, stored));
    }

    @Test
    void theSamePasswordGetsADifferentHashEachTime() {
        assertTrue(!PasswordHasher.hash("same password 1").equals(PasswordHasher.hash("same password 1")));
    }

    @Test
    void thePlainPasswordIsNotInTheStoredValue() {
        assertTrue(!PasswordHasher.hash("visible-password-123").contains("visible-password-123"));
    }

    @Test
    void anOldPlaceholderIsNotAHashAndNeverVerifies() {
        assertTrue(!PasswordHasher.isHash("not-a-login-yet"));
        assertTrue(!PasswordHasher.isHash("x"));
        assertTrue(!PasswordHasher.isHash(null));
        assertTrue(!PasswordHasher.verify("x", "x"));
        assertTrue(!PasswordHasher.verify("not-a-login-yet", "not-a-login-yet"));
    }

    @Test
    void brokenStoredValuesAreRejectedWithoutErrors() {
        assertTrue(!PasswordHasher.isHash("pbkdf2$abc$def$ghi"));
        assertTrue(!PasswordHasher.isHash("pbkdf2$600000$onlytwo"));
        assertTrue(!PasswordHasher.verify("anything at all", "pbkdf2$1$AAAA$AAAA"));
    }

    @Test
    void aRealHashIsRecognisedAndUnicodePasswordsWork() {
        String stored = PasswordHasher.hash("pässwörd-密码-123");
        assertTrue(PasswordHasher.isHash(stored));
        assertTrue(PasswordHasher.verify("pässwörd-密码-123", stored));
        assertEquals(4, stored.split("\\$").length);
    }
}
