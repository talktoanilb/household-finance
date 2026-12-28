package com.household.finance.auth;

import com.household.finance.web.NotSignedInException;
import com.household.finance.web.TooManyAttemptsException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Accounts and browser sessions. Passwords are stored as PBKDF2 hashes (see {@link PasswordHasher}). A session token is
 * random, handed to the browser once, and stored only as a SHA-256 hash. Failures never say whether the email exists.
 * Registration is open only while no account exists; after that, a signed-in member adds the others.
 */
@Service
public class AuthService {

    public static final String COOKIE = "HF_SESSION";
    public static final int SESSION_DAYS = 14;
    static final int MIN_PASSWORD = 10;
    static final int MAX_PASSWORD = 200;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final String WRONG = "Wrong email or password.";
    private static final String DUMMY_HASH = PasswordHasher.hash("not-a-real-password");
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Account(long userId, long householdId, String email, String displayName) {}

    public record Session(String token, Account account) {}

    private final JdbcTemplate jdbc;
    private final LoginThrottle throttle = new LoginThrottle();

    public AuthService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public boolean registrationOpen() {
        return jdbc.queryForObject("SELECT count(*) FROM app_users", Long.class) == 0;
    }

    /** The first account, which also creates the household. Refused once any account exists. */
    @Transactional
    public Account register(String householdName, String email, String displayName, String password) {
        if (!registrationOpen()) {
            throw new IllegalArgumentException(
                    "Registration is closed because an account already exists. Ask a household member to add you.");
        }
        return createAccount(householdName, email, displayName, password);
    }

    @Transactional
    public Account createAccount(String householdName, String email, String displayName, String password) {
        String name = householdName == null || householdName.isBlank() ? "Home" : householdName.trim();
        if (name.length() > 80) {
            throw new IllegalArgumentException("The household name must be 80 characters or fewer.");
        }
        long household = jdbc.queryForObject("INSERT INTO households (name) VALUES (?) RETURNING id", Long.class, name);
        return addMember(household, email, displayName, password);
    }

    @Transactional
    public Account addMember(long householdId, String email, String displayName, String password) {
        String cleanEmail = cleanEmail(email);
        String cleanName = displayName == null ? "" : displayName.trim();
        if (cleanName.isEmpty() || cleanName.length() > 80) {
            throw new IllegalArgumentException("Enter a name of 1 to 80 characters.");
        }
        checkPassword(password);
        try {
            long id = jdbc.queryForObject("""
                    INSERT INTO app_users (household_id, email, display_name, password_hash)
                    VALUES (?, ?, ?, ?) RETURNING id
                    """, Long.class, householdId, cleanEmail, cleanName, PasswordHasher.hash(password));
            return new Account(id, householdId, cleanEmail, cleanName);
        } catch (DuplicateKeyException e) {
            throw new IllegalArgumentException("That email is already used.");
        }
    }

    /**
     * Sets the first password for an account made before sign-in existed (its stored value is not a real hash).
     * An account that already has a password cannot be changed this way.
     */
    @Transactional
    public Account claim(String email, String password) {
        checkPassword(password);
        String key = cleanEmail(email);
        List<Object[]> rows = jdbc.query("""
                SELECT id, household_id, email, display_name, password_hash FROM app_users WHERE lower(email) = ?
                """, (rs, n) -> new Object[] {rs.getLong("id"), rs.getLong("household_id"), rs.getString("email"),
                rs.getString("display_name"), rs.getString("password_hash")}, key);
        if (rows.isEmpty() || PasswordHasher.isHash((String) rows.get(0)[4])) {
            throw new IllegalArgumentException("No account is waiting for a first password under that email.");
        }
        Object[] r = rows.get(0);
        jdbc.update("UPDATE app_users SET password_hash = ? WHERE id = ?", PasswordHasher.hash(password), r[0]);
        return new Account((Long) r[0], (Long) r[1], (String) r[2], (String) r[3]);
    }

    public Session login(String email, String password) {
        String key = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        Instant now = Instant.now();
        if (throttle.isBlocked(key, now)) {
            throw new TooManyAttemptsException();
        }
        List<Object[]> rows = jdbc.query("""
                SELECT id, household_id, email, display_name, password_hash FROM app_users WHERE lower(email) = ?
                """, (rs, n) -> new Object[] {rs.getLong("id"), rs.getLong("household_id"), rs.getString("email"),
                rs.getString("display_name"), rs.getString("password_hash")}, key);
        String stored = rows.isEmpty() ? DUMMY_HASH : (String) rows.get(0)[4];
        boolean ok = password != null && PasswordHasher.verify(password, stored) && !rows.isEmpty();
        if (!ok) {
            throttle.recordFailure(key, now);
            throw new NotSignedInException(WRONG);
        }
        throttle.recordSuccess(key);
        Object[] r = rows.get(0);
        return startSession(new Account((Long) r[0], (Long) r[1], (String) r[2], (String) r[3]));
    }

    @Transactional
    public Session startSession(Account account) {
        jdbc.update("DELETE FROM auth_sessions WHERE expires_at < now()");
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        jdbc.update("INSERT INTO auth_sessions (token_hash, user_id, expires_at) VALUES (?, ?, now() + (? * interval '1 day'))",
                hashToken(token), account.userId(), SESSION_DAYS);
        return new Session(token, account);
    }

    public Optional<Account> resolve(String token) {
        if (token == null || token.isBlank() || token.length() > 100) {
            return Optional.empty();
        }
        List<Account> found = jdbc.query("""
                SELECT u.id, u.household_id, u.email, u.display_name FROM auth_sessions s
                JOIN app_users u ON u.id = s.user_id
                WHERE s.token_hash = ? AND s.expires_at > now()
                """, (rs, n) -> new Account(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4)), hashToken(token));
        return found.stream().findFirst();
    }

    public void logout(String token) {
        if (token != null && !token.isBlank()) {
            jdbc.update("DELETE FROM auth_sessions WHERE token_hash = ?", hashToken(token));
        }
    }

    static String hashToken(String token) {
        return HexFormat.of().formatHex(PasswordHasher.sha256(token));
    }

    private static String cleanEmail(String email) {
        String clean = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (clean.length() > 200 || !EMAIL.matcher(clean).matches()) {
            throw new IllegalArgumentException("Enter a valid email address.");
        }
        return clean;
    }

    private static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new IllegalArgumentException("The password must be " + MIN_PASSWORD + " to " + MAX_PASSWORD + " characters.");
        }
    }
}
