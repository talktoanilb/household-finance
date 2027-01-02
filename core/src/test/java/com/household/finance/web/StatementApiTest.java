package com.household.finance.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

/** Accounts and statement upload through the REST layer. The identity is replaced. Each test is rolled back. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class StatementApiTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @MockitoBean LocalIdentity identity;

    long household;
    long account;

    @BeforeEach
    void seed() {
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('test') RETURNING id", Long.class);
        long user = jdbc.queryForObject("""
                INSERT INTO app_users (household_id, email, display_name, password_hash)
                VALUES (?, 'stmt@example.com', 'Test', 'x') RETURNING id
                """, Long.class, household);
        when(identity.current()).thenReturn(new LocalIdentity.Who(household, user));
        account = jdbc.queryForObject("""
                INSERT INTO financial_accounts (household_id, institution, account_type, display_name, last4)
                VALUES (?, 'Some Bank', 'CHECKING', 'Checking', '5678') RETURNING id
                """, Long.class, household);
    }

    /** Three lines dated within the last three weeks, so the date checks pass whatever today is. */
    private static String csv() {
        DateTimeFormatter f = DateTimeFormatter.ofPattern("M/d/uuuu");
        LocalDate today = LocalDate.now();
        return "Date,Description,Amount\n"
                + today.minusDays(18).format(f) + ",GROCERY MART #12 PLANO TX,-45.20\n"
                + today.minusDays(14).format(f) + ",PAYROLL ACME INC,\"2,000.00\"\n"
                + today.minusDays(10).format(f) + ",ELECTRIC CO BILL PAY,-120.00\n";
    }

    private MockHttpServletRequestBuilder upload(
            String format, String name, byte[] content) {
        return multipart("/api/statements").file(new MockMultipartFile("file", name, "application/octet-stream", content))
                .param("accountId", String.valueOf(account)).param("format", format);
    }

    private int transactions() {
        return jdbc.queryForObject("SELECT count(*) FROM transactions WHERE household_id = ?", Integer.class, household);
    }

    @Test
    void anAccountIsAddedAndListed() throws Exception {
        mvc.perform(post("/api/accounts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"institution\":\"Test Bank\",\"accountType\":\"SAVINGS\",\"displayName\":\"Rainy day\",\"last4\":\"4321\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.last4").value("4321"));
        mvc.perform(get("/api/accounts")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    void anAccountCanBeCorrectedThroughTheApi() throws Exception {
        mvc.perform(put("/api/accounts/" + account).contentType(MediaType.APPLICATION_JSON)
                .content("{\"institution\":\"Some Bank\",\"accountType\":\"CHECKING\",\"displayName\":\"Fixed\",\"last4\":\"1111\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.last4").value("1111")).andExpect(jsonPath("$.displayName").value("Fixed"));
        mvc.perform(get("/api/accounts")).andExpect(jsonPath("$[0].last4").value("1111"));
    }

    @Test
    void aMissingAccountCannotBeCorrected() throws Exception {
        mvc.perform(put("/api/accounts/-1").contentType(MediaType.APPLICATION_JSON)
                .content("{\"institution\":\"Some Bank\",\"accountType\":\"CHECKING\",\"displayName\":\"x\",\"last4\":\"1111\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").exists());
    }

    @Test
    void badAccountInputIsAPlainMessage() throws Exception {
        mvc.perform(post("/api/accounts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"institution\":\"Test Bank\",\"accountType\":\"SAVINGS\",\"displayName\":\"x\",\"last4\":\"12\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").exists());
    }

    @Test
    void anUnknownFormatIsRefused() throws Exception {
        mvc.perform(upload("EXCEL", "s.xlsx", new byte[] {1, 2, 3})).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").exists());
        assertEquals(0, transactions());
    }

    @Test
    void aFirstCsvComesBackAsAProposalAndSavesNothing() throws Exception {
        mvc.perform(upload("CSV", "s.csv", csv().getBytes(StandardCharsets.UTF_8))).andExpect(status().isOk())
                .andExpect(jsonPath("$.proposal.complete").value(true)).andExpect(jsonPath("$.outcome").doesNotExist());
        assertEquals(0, transactions());
    }

    @Test
    void confirmingTheProposalImportsTheLines() throws Exception {
        byte[] file = csv().getBytes(StandardCharsets.UTF_8);
        String first = mvc.perform(upload("CSV", "s.csv", file)).andReturn().getResponse().getContentAsString();
        JsonNode layout = json.readTree(first).get("proposal").get("layout");
        mvc.perform(upload("CSV", "s.csv", file).param("layout", layout.toString())).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome.status").value("COMMITTED")).andExpect(jsonPath("$.outcome.imported").value(3));
        assertEquals(3, transactions());
    }

    @Test
    void theSameCsvIsNotImportedTwice() throws Exception {
        byte[] file = csv().getBytes(StandardCharsets.UTF_8);
        String first = mvc.perform(upload("CSV", "s.csv", file)).andReturn().getResponse().getContentAsString();
        String layout = json.readTree(first).get("proposal").get("layout").toString();
        mvc.perform(upload("CSV", "s.csv", file).param("layout", layout));
        mvc.perform(upload("CSV", "s.csv", file)).andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome.status").value("ALREADY_IMPORTED"));
        assertEquals(3, transactions());
    }

    @Test
    void columnChoicesThatCannotBeReadAreRefused() throws Exception {
        mvc.perform(upload("CSV", "s.csv", csv().getBytes(StandardCharsets.UTF_8)).param("layout", "{not json"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").exists());
        assertEquals(0, transactions());
    }

    @Test
    void aPdfThatIsNotTheChosenStatementIsRefusedAndSavesNothing() throws Exception {
        mvc.perform(upload("CHASE_CHECKING_PDF", "s.pdf", "not a pdf".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.outcome.status").value("REJECTED"));
        assertEquals(0, transactions());
    }

    @Test
    void anAccountOfAnotherHouseholdIsRefused() throws Exception {
        long other = jdbc.queryForObject("INSERT INTO households (name) VALUES ('other') RETURNING id", Long.class);
        long foreign = jdbc.queryForObject("""
                INSERT INTO financial_accounts (household_id, institution, account_type, display_name, last4)
                VALUES (?, 'Other Bank', 'CHECKING', 'Theirs', '9999') RETURNING id
                """, Long.class, other);
        mvc.perform(multipart("/api/statements")
                .file(new MockMultipartFile("file", "s.csv", "text/csv", csv().getBytes(StandardCharsets.UTF_8)))
                .param("accountId", String.valueOf(foreign)).param("format", "CSV"))
                .andExpect(status().isBadRequest());
        assertTrue(transactions() == 0);
    }
}
