package com.household.finance.web;

import com.household.finance.auth.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Thin REST layer for sign-in. The session cookie is HttpOnly and SameSite=Lax (and Secure when the request is HTTPS).
 * Request bodies, which hold passwords, are never logged or echoed.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    public record Status(boolean signedIn, boolean registrationOpen, boolean authRequired) {}

    public record Me(long userId, long householdId, String email, String displayName) {}

    public record RegisterRequest(String householdName, String email, String displayName, String password) {}

    public record LoginRequest(String email, String password) {}

    public record MemberRequest(String email, String displayName, String password) {}

    private final AuthService auth;
    private final LocalIdentity identity;
    private final boolean authRequired;

    public AuthController(AuthService auth, LocalIdentity identity,
                          @org.springframework.beans.factory.annotation.Value("${household.auth.required:true}") boolean authRequired) {
        this.auth = auth;
        this.identity = identity;
        this.authRequired = authRequired;
    }

    @GetMapping("/status")
    public Status status() {
        return new Status(identity.signedIn().isPresent(), auth.registrationOpen(), authRequired);
    }

    @GetMapping("/me")
    public Me me() {
        var who = identity.current();
        return identity.signedIn()
                .map(a -> new Me(a.userId(), a.householdId(), a.email(), a.displayName()))
                .orElseGet(() -> new Me(who.userId(), who.householdId(), "", ""));
    }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public Me register(@RequestBody RegisterRequest body, HttpServletRequest request, HttpServletResponse response) {
        var account = auth.register(body.householdName(), body.email(), body.displayName(), body.password());
        return signIn(auth.startSession(account), request, response);
    }

    @PostMapping("/login")
    public Me login(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        return signIn(auth.login(body.email(), body.password()), request, response);
    }

    /** Sets the first password of an account made before sign-in existed. Only from this computer. */
    @PostMapping("/claim")
    public Me claim(@RequestBody LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
        if (!isLoopback(request.getRemoteAddr())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
        var account = auth.claim(body.email(), body.password());
        return signIn(auth.startSession(account), request, response);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        auth.logout(LocalIdentity.sessionToken(request));
        response.addHeader(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO, request.isSecure()).toString());
    }

    /** A signed-in member adds another member to the same household. */
    @PostMapping("/members")
    @ResponseStatus(HttpStatus.CREATED)
    public Me addMember(@RequestBody MemberRequest body) {
        var who = identity.current();
        var account = auth.addMember(who.householdId(), body.email(), body.displayName(), body.password());
        return new Me(account.userId(), account.householdId(), account.email(), account.displayName());
    }

    private Me signIn(AuthService.Session session, HttpServletRequest request, HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE,
                cookie(session.token(), Duration.ofDays(AuthService.SESSION_DAYS), request.isSecure()).toString());
        var a = session.account();
        return new Me(a.userId(), a.householdId(), a.email(), a.displayName());
    }

    private static ResponseCookie cookie(String value, Duration maxAge, boolean secure) {
        return ResponseCookie.from(AuthService.COOKIE, value).httpOnly(true).secure(secure).sameSite("Lax")
                .path("/").maxAge(maxAge).build();
    }

    static boolean isLoopback(String address) {
        return "127.0.0.1".equals(address) || "::1".equals(address) || "0:0:0:0:0:0:0:1".equals(address);
    }
}
