package com.household.finance.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** With AUTH_REQUIRED=false the app still acts as the first member, as before sign-in existed. */
@SpringBootTest(properties = "household.auth.required=false")
@AutoConfigureMockMvc
@Transactional
class AuthOffTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    @Test
    void noSessionIsNeededWhenSignInIsSwitchedOff() throws Exception {
        long household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('off') RETURNING id", Long.class);
        jdbc.update("INSERT INTO app_users (household_id, email, display_name, password_hash) VALUES (?, ?, 'Off', 'x')",
                household, "off-" + UUID.randomUUID() + "@example.com");
        mvc.perform(get("/api/anomalies")).andExpect(status().isOk());
    }
}
