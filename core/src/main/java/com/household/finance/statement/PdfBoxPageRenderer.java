package com.household.finance.statement;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.springframework.stereotype.Component;

/**
 * Renders PDF pages to PNG images with PDFBox, at a resolution Tesseract reads well. Used only for a PDF that has
 * no text layer (a scan); a text-layer PDF never reaches this class.
 */
@Component
public class PdfBoxPageRenderer implements PdfPageRenderer {

    private static final float DPI = 200f;

    @Override
    public List<byte[]> renderPages(byte[] pdf, int maxPages) throws IOException {
        List<byte[]> pages = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(doc);
            int count = Math.min(doc.getNumberOfPages(), Math.max(0, maxPages));
            for (int i = 0; i < count; i++) {
                BufferedImage image = renderer.renderImageWithDPI(i, DPI);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                ImageIO.write(image, "png", out);
                pages.add(out.toByteArray());
            }
        }
        return pages;
    }
}
