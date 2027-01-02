package com.household.finance.web;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** The summary through the REST layer. The identity is replaced. Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SummaryApiTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean LocalIdentity identity;

    @BeforeEach
    void seed() {
        long household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('test') RETURNING id", Long.class);
        long user = jdbc.queryForObject("""
                INSERT INTO app_users (household_id, email, display_name, password_hash)
                VALUES (?, 'summary@example.com', 'Test', 'x') RETURNING id
                """, Long.class, household);
        when(identity.current()).thenReturn(new LocalIdentity.Who(household, user));
        jdbc.update("""
                INSERT INTO transactions (household_id, posted_on, vendor, amount, direction, source, status, category_code)
                VALUES (?, DATE '2026-11-03', 'Zeta Grocer', 40.00, 'EXPENSE', 'STATEMENT', 'POSTED', 'groceries')
                """, household);
    }

    @Test
    void theNewestMonthIsUsedByDefault() throws Exception {
        mvc.perform(get("/api/summary")).andExpect(status().isOk()).andExpect(jsonPath("$.month").value("2026-11"))
                .andExpect(jsonPath("$.spent").value(40.0)).andExpect(jsonPath("$.categories[0].label").value("Groceries"));
    }

    @Test
    void aBadMonthIsAPlainMessage() throws Exception {
        mvc.perform(get("/api/summary").param("month", "December")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").exists());
    }

    @Test
    void withoutSignInTheSummaryIsRefused() throws Exception {
        when(identity.current()).thenThrow(new NotSignedInException("Sign in first."));
        mvc.perform(get("/api/summary")).andExpect(status().isUnauthorized());
    }
}
