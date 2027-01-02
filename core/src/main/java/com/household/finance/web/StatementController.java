package com.household.finance.web;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.household.finance.account.AccountService;
import com.household.finance.ingest.CardPdfImporter;
import com.household.finance.ingest.ChasePdfImporter;
import com.household.finance.ingest.ImportOutcome;
import com.household.finance.ingest.LearnedCsvImporter;
import com.household.finance.statement.CardPdfStatementParser.Issuer;
import com.household.finance.statement.CsvLayout;
import com.household.finance.statement.LayoutProposal;
import java.io.IOException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Thin REST layer over statement import. The format is named by the caller (a PDF layout, or CSV); nothing is
 * guessed from the file. PDFs go through their importers. A CSV of an unfamiliar shape first comes back as a
 * proposal to check; sending the proposal back confirms it. No logic lives here, and file contents are never echoed.
 * Lines are verified in Java; anything unclear becomes a question answered on the upload page before anything is saved.
 */
@RestController
@RequestMapping("/api/statements")
public class StatementController {

    /** Exactly one of outcome (the file was processed) or proposal (the user must confirm the CSV columns). */
    public record StatementResult(ImportOutcome outcome, LayoutProposal proposal) {}

    private final ChasePdfImporter chasePdf;
    private final CardPdfImporter cardPdf;
    private final LearnedCsvImporter csv;
    private final AccountService accounts;
    private final LocalIdentity identity;
    private final ObjectMapper json;

    public StatementController(ChasePdfImporter chasePdf, CardPdfImporter cardPdf, LearnedCsvImporter csv,
                               AccountService accounts, LocalIdentity identity, ObjectMapper json) {
        this.chasePdf = chasePdf;
        this.cardPdf = cardPdf;
        this.csv = csv;
        this.accounts = accounts;
        this.identity = identity;
        this.json = json;
    }

    /**
     * {@code format}: CHASE_CHECKING_PDF, DISCOVER_PDF, CHASE_CARD_PDF, CITI_COSTCO_PDF or CSV.
     * {@code layout} (CSV only, optional) is the layout the user confirmed, as JSON, exactly as proposed earlier.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<StatementResult> upload(@RequestParam("accountId") long accountId,
                                                  @RequestParam("format") String format,
                                                  @RequestParam("file") MultipartFile file,
                                                  @RequestParam(value = "layout", required = false) String layout) throws IOException {
        LocalIdentity.Who who = identity.current();
        accounts.requireInHousehold(who.householdId(), accountId);
        byte[] bytes = file.getBytes();
        ImportOutcome outcome;
        switch (format == null ? "" : format) {
            case "CHASE_CHECKING_PDF" -> outcome = chasePdf.importChaseCheckingPdf(who.householdId(), accountId, who.userId(), bytes);
            case "DISCOVER_PDF" -> outcome = cardPdf.importCardPdf(who.householdId(), accountId, who.userId(), Issuer.DISCOVER, bytes);
            case "CHASE_CARD_PDF" -> outcome = cardPdf.importCardPdf(who.householdId(), accountId, who.userId(), Issuer.CHASE_CARD, bytes);
            case "CITI_COSTCO_PDF" -> outcome = cardPdf.importCardPdf(who.householdId(), accountId, who.userId(), Issuer.CITI_COSTCO, bytes);
            case "CSV" -> {
                return csvResult(who, accountId, bytes, layout);
            }
            default -> throw new IllegalArgumentException("Choose the kind of statement: a PDF layout or a CSV.");
        }
        return respond(new StatementResult(outcome, null));
    }

    private ResponseEntity<StatementResult> csvResult(LocalIdentity.Who who, long accountId, byte[] bytes, String layout) {
        LearnedCsvImporter.Result result;
        if (layout == null || layout.isBlank()) {
            result = csv.importCsv(who.householdId(), accountId, who.userId(), bytes);
        } else {
            CsvLayout choice;
            try {
                choice = json.readValue(layout, CsvLayout.class);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("The column choices could not be read. Nothing was saved.");
            }
            result = csv.confirmLayoutAndImport(who.householdId(), accountId, who.userId(), bytes, choice);
        }
        return respond(new StatementResult(result.outcome(), result.proposal()));
    }

    /** A file that did not match is 422; every other outcome is a normal answer for the page to show. */
    private static ResponseEntity<StatementResult> respond(StatementResult result) {
        boolean rejected = result.outcome() != null && result.outcome().status() == ImportOutcome.Status.REJECTED;
        return ResponseEntity.status(rejected ? HttpStatus.UNPROCESSABLE_ENTITY : HttpStatus.OK).body(result);
    }
}
