package com.household.finance.web;

import com.household.finance.auth.AuthService;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Who is making this request. Controllers call {@link #current()} and pass the household to services, which scope every
 * query by it, so the services do not know or care how the member was found.
 * <p>
 * By default (household.auth.required=true) the member comes from the sign-in session cookie, and a request with no
 * valid session fails with 401. Setting AUTH_REQUIRED=false brings back the old local-only behaviour (act as the first
 * member in the database) for use on your own machine; the server still listens on 127.0.0.1 unless BIND_ADDRESS says
 * otherwise.
 */
@Component
public class LocalIdentity {

    public record Who(long householdId, long userId) {}

    private final JdbcTemplate jdbc;
    private final AuthService auth;
    private final boolean required;

    public LocalIdentity(JdbcTemplate jdbc, AuthService auth, @Value("${household.auth.required:true}") boolean required) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.required = required;
    }

    public Who current() {
        Optional<AuthService.Account> account = signedIn();
        if (account.isPresent()) {
            return new Who(account.get().householdId(), account.get().userId());
        }
        if (required) {
            throw new NotSignedInException("Sign in first.");
        }
        List<Who> found = jdbc.query("SELECT household_id, id FROM app_users ORDER BY id LIMIT 1",
                (rs, n) -> new Who(rs.getLong(1), rs.getLong(2)));
        if (found.isEmpty()) {
            throw new NoLocalUserException();
        }
        return found.get(0);
    }

    /** The account behind this request's session cookie, if there is a valid one. */
    public Optional<AuthService.Account> signedIn() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)) {
            return Optional.empty();
        }
        return auth.resolve(sessionToken(attributes.getRequest()));
    }

    public static String sessionToken(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie c : cookies) {
            if (AuthService.COOKIE.equals(c.getName())) {
                return c.getValue();
            }
        }
        return null;
    }
}
