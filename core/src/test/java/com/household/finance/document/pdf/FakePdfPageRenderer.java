package com.household.finance.document.pdf;

import com.household.finance.statement.PdfPageRenderer;
import java.io.IOException;
import java.util.List;

/** Test double: returns fixed page images for any PDF bytes, without using PDFBox. */
public class FakePdfPageRenderer implements PdfPageRenderer {

    public List<byte[]> nextPages = List.of();
    public RuntimeException nextFailure;
    public Integer lastMaxPages;

    @Override
    public List<byte[]> renderPages(byte[] pdf, int maxPages) throws IOException {
        lastMaxPages = maxPages;
        if (nextFailure != null) {
            throw nextFailure;
        }
        return nextPages;
    }
}
