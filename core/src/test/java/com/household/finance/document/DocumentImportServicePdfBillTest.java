package com.household.finance.document;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.household.finance.document.ai.FakeAiReader;
import com.household.finance.document.pdf.FakePdfPageRenderer;
import com.household.finance.document.pdf.FakePdfTextExtractor;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/**
 * A bill submitted as a PDF, with a fake {@link com.household.finance.statement.PdfTextExtractor} and a fake
 * {@link com.household.finance.statement.PdfPageRenderer} so no real PDF file or PDFBox call is needed.
 * Hand-checked: "Amount due: $142.37" on 10/15/2026.
 */
@SpringBootTest
@Transactional
class DocumentImportServicePdfBillTest {

    private static final String BILL_PDF_TEXT = """
            SYNTHETIC POWER CO
            Account: TEST-0000
            Service period: 09/01/2026 - 09/30/2026
            Due date: 10/15/2026
            Amount due: $142.37
            """;

    @Autowired JdbcTemplate jdbc;

    FakePdfTextExtractor pdfText;
    FakePdfPageRenderer pdfPages;
    /** Text the fake OCR engine returns, one entry per rendered page it is asked to read, in order.
     * Null (the default) means OCR must not be called at all. */
    List<String> scanPageTexts;
    AtomicInteger scanOcrCalls;
    DocumentImportService service;
    long household;
    long user;

    @BeforeEach
    void seed() {
        pdfText = new FakePdfTextExtractor();
        pdfText.nextText = BILL_PDF_TEXT;
        pdfPages = new FakePdfPageRenderer();
        scanOcrCalls = new AtomicInteger();
        OcrEngine scanOcr = image -> {
            if (scanPageTexts == null) {
                throw new IllegalStateException("A text-layer PDF bill must not use OCR.");
            }
            int i = scanOcrCalls.getAndIncrement();
            return i < scanPageTexts.size() ? scanPageTexts.get(i) : "";
        };
        service = new DocumentImportService(jdbc, scanOcr, new FakeAiReader(), pdfText, pdfPages,
                Clock.fixed(Instant.parse("2026-10-20T12:00:00Z"), ZoneOffset.UTC));
        household = jdbc.queryForObject("INSERT INTO households (name) VALUES ('test') RETURNING id", Long.class);
        user = jdbc.queryForObject("""
                INSERT INTO app_users (household_id, email, display_name, password_hash)
                VALUES (?, 'test@example.com', 'Test', 'x') RETURNING id
                """, Long.class, household);
    }

    private static byte[] pdf(int seed) {
        return new byte[] {'%', 'P', 'D', 'F', '-', '1', '.', '4', (byte) seed};
    }

    private static byte[] renderedPage(int seed) {
        return new byte[] {(byte) 0x89, 'P', 'N', 'G', (byte) seed};
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    @Test
    void uploadingProposesValuesButSavesNothing() {
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.NEEDS_CONFIRMATION, out.status());
        assertEquals(DocumentKind.BILL, out.proposal().kind());
        assertEquals(new BigDecimal("142.37"), out.proposal().amount());
        assertEquals(LocalDate.of(2026, 10, 15), out.proposal().date());
        assertEquals(0, count("SELECT count(*) FROM transactions WHERE household_id = ?", household));
    }

    @Test
    void confirmingSavesExactlyOneTransaction() {
        DocumentOutcome up = service.uploadPdfBill(household, user, pdf(1));
        DocumentOutcome out = service.confirm(household, up.importId(), user, up.proposal(), "utilities", null);
        assertEquals(DocumentOutcome.Status.COMMITTED, out.status());
        assertEquals(1, count("SELECT count(*) FROM transactions WHERE household_id = ?", household));
        assertEquals("PENDING", jdbc.queryForObject(
                "SELECT status FROM transactions WHERE id = ?", String.class, out.transactionId()));
    }

    @Test
    void anUnreadablePdfIsRefused() {
        pdfText.nextFailure = new RuntimeException("bad PDF");
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.REJECTED, out.status());
        assertTrue(out.messages().get(0).contains("could not be read"), out.messages().toString());
    }

    @Test
    void notAPdfIsRejectedBeforeAnyExtraction() {
        DocumentOutcome out = service.uploadPdfBill(household, user, new byte[] {1, 2, 3});
        assertEquals(DocumentOutcome.Status.REJECTED, out.status());
        assertTrue(out.messages().get(0).contains("Only PDF files"), out.messages().toString());
    }

    @Test
    void rePickingTheSamePendingPdfResumesInsteadOfBeingRefused() {
        DocumentOutcome first = service.uploadPdfBill(household, user, pdf(1));
        DocumentOutcome second = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.NEEDS_CONFIRMATION, second.status());
        assertEquals(first.importId(), second.importId());
        assertEquals(new BigDecimal("142.37"), second.proposal().amount());
    }

    @Test
    void onlyACommittedPdfBillIsRefused() {
        DocumentOutcome up = service.uploadPdfBill(household, user, pdf(1));
        service.confirm(household, up.importId(), user, up.proposal(), null, null);
        DocumentOutcome again = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.ALREADY_IMPORTED, again.status());
    }

    @Test
    void aPdfBillWithAnUnclearAmountIsNotGuessed() {
        pdfText.nextText = "SYNTHETIC POWER CO\nDue date: 10/15/2026\n";   // no "Amount due" line
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.NEEDS_CONFIRMATION, out.status());
        assertEquals(null, out.proposal().amount());
        assertTrue(out.messages().stream().anyMatch(m -> m.toLowerCase().contains("amount")));
    }

    // --- Scanned PDFs (no text layer): rendered to images and read the same way a photo is ---

    @Test
    void aScannedPdfIsRenderedAndReadByOcr() {
        pdfText.nextText = "   ";   // no text layer
        pdfPages.nextPages = List.of(renderedPage(1));
        scanPageTexts = List.of(BILL_PDF_TEXT);
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.NEEDS_CONFIRMATION, out.status());
        assertEquals(new BigDecimal("142.37"), out.proposal().amount());
        assertEquals(LocalDate.of(2026, 10, 15), out.proposal().date());
        assertTrue(out.messages().stream().anyMatch(m -> m.contains("read as a scan")), out.messages().toString());
        assertEquals(DocumentImportService.MAX_SCAN_PAGES, pdfPages.lastMaxPages.intValue());
    }

    @Test
    void confirmingAScannedPdfBillStillRunsTheSameJavaChecks() {
        pdfText.nextText = "   ";
        pdfPages.nextPages = List.of(renderedPage(1));
        scanPageTexts = List.of(BILL_PDF_TEXT);
        DocumentOutcome up = service.uploadPdfBill(household, user, pdf(1));
        DocumentOutcome out = service.confirm(household, up.importId(), user, up.proposal(), null, null);
        assertEquals(DocumentOutcome.Status.COMMITTED, out.status());
        assertEquals(1, count("SELECT count(*) FROM transactions WHERE household_id = ?", household));
    }

    @Test
    void aScannedPdfThatCannotBeRenderedIsRefused() {
        pdfText.nextText = "   ";
        pdfPages.nextFailure = new RuntimeException("not a real PDF renderer in this fake");
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.REJECTED, out.status());
        assertTrue(out.messages().get(0).contains("could not be rendered"), out.messages().toString());
        assertEquals(0, count("SELECT count(*) FROM document_imports WHERE household_id = ?", household));
    }

    @Test
    void aScannedPdfThatOcrCannotReadIsRefused() {
        pdfText.nextText = "   ";
        pdfPages.nextPages = List.of(renderedPage(1));
        scanPageTexts = List.of("   ");   // OCR runs but finds nothing usable
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.REJECTED, out.status());
        assertTrue(out.messages().get(0).contains("No text could be read"), out.messages().toString());
    }

    @Test
    void aScannedPdfWithSeveralPagesCombinesTheirText() {
        pdfText.nextText = "   ";
        // The amount is on page 1, the due date on page 2; neither page alone has both.
        pdfPages.nextPages = List.of(renderedPage(1), renderedPage(2));
        scanPageTexts = List.of(
                "SYNTHETIC POWER CO\nAmount due: $142.37\n",
                "SYNTHETIC POWER CO\nDue date: 10/15/2026\n");
        DocumentOutcome out = service.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.NEEDS_CONFIRMATION, out.status());
        assertEquals(new BigDecimal("142.37"), out.proposal().amount());
        assertEquals(LocalDate.of(2026, 10, 15), out.proposal().date());
        assertEquals(2, scanOcrCalls.get());
    }

    @Test
    void oneUnreadablePageDoesNotBlockTheOthers() {
        pdfText.nextText = "   ";
        pdfPages.nextPages = List.of(renderedPage(1), renderedPage(2));
        OcrEngine failFirstThenSucceed = image -> {
            if (scanOcrCalls.getAndIncrement() == 0) {
                throw new java.io.IOException("page 1 could not be read");
            }
            return BILL_PDF_TEXT;
        };
        DocumentImportService withFlakyOcr = new DocumentImportService(jdbc, failFirstThenSucceed,
                new FakeAiReader(), pdfText, pdfPages, Clock.fixed(Instant.parse("2026-10-20T12:00:00Z"), ZoneOffset.UTC));
        DocumentOutcome out = withFlakyOcr.uploadPdfBill(household, user, pdf(1));
        assertEquals(DocumentOutcome.Status.NEEDS_CONFIRMATION, out.status());
        assertEquals(new BigDecimal("142.37"), out.proposal().amount());
    }

    @Test
    void aiReadingIsNeverOfferedForAScannedPdfEither() {
        pdfText.nextText = "   ";
        pdfPages.nextPages = List.of(renderedPage(1));
        scanPageTexts = List.of(BILL_PDF_TEXT);
        FakeAiReader ai = new FakeAiReader();
        DocumentImportService withAi = new DocumentImportService(jdbc,
                image -> scanPageTexts.get(0), ai, pdfText, pdfPages,
                Clock.fixed(Instant.parse("2026-10-20T12:00:00Z"), ZoneOffset.UTC));
        withAi.uploadPdfBill(household, user, pdf(2));
        assertNull(ai.lastImageSeen);
        assertEquals(0, ai.callCount);
    }
}
