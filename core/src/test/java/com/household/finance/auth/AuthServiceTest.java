package com.household.finance.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.household.finance.web.NotSignedInException;
import com.household.finance.web.TooManyAttemptsException;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** Accounts and sessions against PostgreSQL. Each test is rolled back. Data is synthetic. */
@SpringBootTest
@Transactional
class AuthServiceTest {

    private static final String PASSWORD = "a long test password";

    @Autowired AuthService service;
    @Autowired JdbcTemplate jdbc;

    String email;

    @BeforeEach
    void unique() {
        email = "auth-" + UUID.randomUUID() + "@example.com";
    }

    @Test
    void theRightPasswordSignsInAndTheTokenResolvesToTheAccount() {
        var account = service.createAccount("Test home", email, "Tester", PASSWORD);
        var session = service.login(email, PASSWORD);
        assertEquals(account.userId(), session.account().userId());
        var resolved = service.resolve(session.token());
        assertTrue(resolved.isPresent());
        assertEquals(account.householdId(), resolved.get().householdId());
    }

    @Test
    void emailIsNotCaseSensitive() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        assertTrue(service.login(email.toUpperCase(), PASSWORD).token().length() > 20);
    }

    @Test
    void wrongPasswordAndUnknownEmailGiveTheSameMessage() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        var wrong = assertThrows(NotSignedInException.class, () -> service.login(email, "not the password"));
        var unknown = assertThrows(NotSignedInException.class,
                () -> service.login("nobody-" + UUID.randomUUID() + "@example.com", PASSWORD));
        assertEquals("Wrong email or password.", wrong.getMessage());
        assertEquals(wrong.getMessage(), unknown.getMessage());
    }

    @Test
    void fiveWrongTriesBlockEvenTheRightPassword() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        for (int i = 0; i < 5; i++) {
            assertThrows(NotSignedInException.class, () -> service.login(email, "wrong password " + email));
        }
        assertThrows(TooManyAttemptsException.class, () -> service.login(email, PASSWORD));
    }

    @Test
    void onlyAHashOfTheTokenIsStored() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        String token = service.login(email, PASSWORD).token();
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM auth_sessions WHERE token_hash = ?", Integer.class, token));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM auth_sessions WHERE token_hash = ?", Integer.class,
                AuthService.hashToken(token)));
    }

    @Test
    void passwordsAreStoredHashedNotPlain() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        String stored = jdbc.queryForObject("SELECT password_hash FROM app_users WHERE email = ?", String.class, email);
        assertTrue(PasswordHasher.isHash(stored));
        assertTrue(!stored.contains(PASSWORD));
    }

    @Test
    void signingOutEndsTheSession() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        String token = service.login(email, PASSWORD).token();
        service.logout(token);
        assertTrue(service.resolve(token).isEmpty());
    }

    @Test
    void anExpiredSessionDoesNotResolve() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        String token = service.login(email, PASSWORD).token();
        jdbc.update("UPDATE auth_sessions SET expires_at = now() - interval '1 minute'");
        assertTrue(service.resolve(token).isEmpty());
    }

    @Test
    void garbageTokensDoNotResolve() {
        assertTrue(service.resolve(null).isEmpty());
        assertTrue(service.resolve("").isEmpty());
        assertTrue(service.resolve("not-a-session").isEmpty());
        assertTrue(service.resolve("x".repeat(500)).isEmpty());
    }

    @Test
    void registrationIsRefusedOnceAnAccountExists() {
        service.createAccount("Test home", email, "Tester", PASSWORD);
        assertTrue(!service.registrationOpen());
        assertThrows(IllegalArgumentException.class,
                () -> service.register("Other", "second-" + email, "Second", PASSWORD));
    }

    @Test
    void anAccountFromBeforeSignInCanClaimItsFirstPasswordOnce() {
        long household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('legacy') RETURNING id", Long.class);
        jdbc.update("INSERT INTO app_users (household_id, email, display_name, password_hash) VALUES (?, ?, 'Old', 'not-a-login-yet')",
                household, email);
        assertThrows(NotSignedInException.class, () -> service.login(email, "not-a-login-yet"));
        var account = service.claim(email, PASSWORD);
        assertEquals(household, account.householdId());
        assertTrue(service.login(email, PASSWORD).token().length() > 20);
        assertThrows(IllegalArgumentException.class, () -> service.claim(email, "another long password"));
    }

    @Test
    void claimingAnUnknownEmailIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> service.claim("nobody-" + email, PASSWORD));
    }

    @Test
    void aMemberIsAddedToTheSameHousehold() {
        var first = service.createAccount("Test home", email, "Tester", PASSWORD);
        String second = "second-" + email;
        var added = service.addMember(first.householdId(), second, "Second", "another long password");
        assertEquals(first.householdId(), added.householdId());
        assertEquals(added.userId(), service.login(second, "another long password").account().userId());
    }

    @Test
    void weakInputIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> service.createAccount("Test home", email, "Tester", "short"));
        assertThrows(IllegalArgumentException.class, () -> service.createAccount("Test home", "not-an-email", "Tester", PASSWORD));
        assertThrows(IllegalArgumentException.class, () -> service.createAccount("Test home", email, " ", PASSWORD));
    }

    @Test
    void aUsedEmailIsRefused() {
        var first = service.createAccount("Test home", email, "Tester", PASSWORD);
        assertThrows(IllegalArgumentException.class, () -> service.addMember(first.householdId(), email, "Copy", PASSWORD));
    }
}
