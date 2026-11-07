package com.household.finance.statement;

import java.io.IOException;
import java.util.List;

/**
 * Renders the pages of a PDF to flat images (PNG bytes), for a PDF that turns out to have no text layer (a scan),
 * so its pages can be read the same way a photo is, by OCR. Only proposes pixels; nothing here decides what, if
 * anything, they say.
 */
public interface PdfPageRenderer {

    /** Renders up to {@code maxPages} pages, in page order, starting from the first. */
    List<byte[]> renderPages(byte[] pdf, int maxPages) throws IOException;
}
