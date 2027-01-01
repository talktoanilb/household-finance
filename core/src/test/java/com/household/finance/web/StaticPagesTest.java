package com.household.finance.web;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

/** The pages are plain files served without sign-in; the data behind them is not. */
@SpringBootTest
@AutoConfigureMockMvc
class StaticPagesTest {

    @Autowired MockMvc mvc;

    private String page(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void theHomePageIsServed() throws Exception {
        assertTrue(page("/index.html").contains("Needs your attention"));
    }

    @Test
    void theUploadPageMovedToItsOwnAddress() throws Exception {
        assertTrue(page("/upload.html").contains("Add a bill or receipt"));
    }

    @Test
    void theLoginPageIsServed() throws Exception {
        assertTrue(page("/login.html").contains("Sign in"));
    }

    @Test
    void theDataBehindThePagesStillNeedsSignIn() throws Exception {
        mvc.perform(get("/api/subscriptions")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/matches")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/transactions/uncategorized")).andExpect(status().isUnauthorized());
    }
}
