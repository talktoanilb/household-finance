package com.household.finance.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Sign-in through the REST layer with the real identity (sign-in required). Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AuthApiTest {

    private static final String PASSWORD = "a long test password";

    @Autowired MockMvc mvc;
    @Autowired AuthService service;
    @Autowired JdbcTemplate jdbc;

    String email;

    @BeforeEach
    void seed() {
        email = "api-" + UUID.randomUUID() + "@example.com";
        service.createAccount("Test home", email, "Tester", PASSWORD);
    }

    private String loginBody(String password) {
        return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
    }

    private String signIn() throws Exception {
        String header = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody(PASSWORD)))
                .andExpect(status().isOk()).andReturn().getResponse().getHeader("Set-Cookie");
        int start = header.indexOf("HF_SESSION=") + "HF_SESSION=".length();
        return header.substring(start, header.indexOf(';', start));
    }

    @Test
    void aRequestWithoutASessionIsRefused() throws Exception {
        mvc.perform(get("/api/anomalies")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Sign in first."));
    }

    @Test
    void signingInGivesAnHttpOnlyCookieAndAccess() throws Exception {
        String header = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody(PASSWORD)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email))
                .andReturn().getResponse().getHeader("Set-Cookie");
        assertTrue(header.contains("HttpOnly"));
        assertTrue(header.contains("SameSite=Lax"));
        String token = signIn();
        mvc.perform(get("/api/anomalies").cookie(new Cookie("HF_SESSION", token))).andExpect(status().isOk())
                .andExpect(jsonPath("$").isEmpty());
    }

    @Test
    void aWrongPasswordIsRefusedWithoutACookie() throws Exception {
        var result = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content(loginBody("not the password")))
                .andExpect(status().isUnauthorized()).andReturn();
        assertEquals(null, result.getResponse().getHeader("Set-Cookie"));
    }

    @Test
    void signingOutEndsTheSession() throws Exception {
        String token = signIn();
        mvc.perform(post("/api/auth/logout").cookie(new Cookie("HF_SESSION", token))).andExpect(status().isNoContent());
        mvc.perform(get("/api/anomalies").cookie(new Cookie("HF_SESSION", token))).andExpect(status().isUnauthorized());
    }

    @Test
    void statusSaysWhetherTheCallerIsSignedIn() throws Exception {
        mvc.perform(get("/api/auth/status")).andExpect(status().isOk()).andExpect(jsonPath("$.signedIn").value(false))
                .andExpect(jsonPath("$.authRequired").value(true));
        String token = signIn();
        mvc.perform(get("/api/auth/status").cookie(new Cookie("HF_SESSION", token)))
                .andExpect(jsonPath("$.signedIn").value(true));
    }

    @Test
    void aSignedInMemberCanAddAnotherMember() throws Exception {
        String token = signIn();
        String second = "second-" + email;
        mvc.perform(post("/api/auth/members").cookie(new Cookie("HF_SESSION", token)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + second + "\",\"displayName\":\"Second\",\"password\":\"another long password\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.email").value(second));
    }

    @Test
    void addingAMemberNeedsASession() throws Exception {
        mvc.perform(post("/api/auth/members").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"x@example.com\",\"displayName\":\"X\",\"password\":\"another long password\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void claimingAFirstPasswordWorksFromThisComputerOnly() throws Exception {
        String legacy = "legacy-" + email;
        long household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('legacy') RETURNING id", Long.class);
        jdbc.update("INSERT INTO app_users (household_id, email, display_name, password_hash) VALUES (?, ?, 'Old', 'x')",
                household, legacy);
        String body = "{\"email\":\"" + legacy + "\",\"password\":\"" + PASSWORD + "\"}";
        mvc.perform(post("/api/auth/claim").contentType(MediaType.APPLICATION_JSON).content(body)
                .with(request -> {
                    request.setRemoteAddr("10.1.2.3");
                    return request;
                })).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/claim").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andExpect(jsonPath("$.email").value(legacy));
    }
}
