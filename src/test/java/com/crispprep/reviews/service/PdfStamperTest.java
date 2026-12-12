package com.crispprep.reviews.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;

import static org.junit.jupiter.api.Assertions.*;

class PdfStamperTest {

    private static byte[] blankPdf(int pages) throws Exception {
        try (PDDocument d = new PDDocument()) {
            for (int i = 0; i < pages; i++) d.addPage(new PDPage(PDRectangle.A4));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            d.save(out);
            return out.toByteArray();
        }
    }

    @Test
    void stampsEveryPageAndHidesTheOrderInTheProperties() throws Exception {
        byte[] out = new PdfStamper().stamp(blankPdf(3), "ravi@example.com",
                "Licensed to ravi@example.com - Order CP-261212-ABCDE - 12 Dec 2026", "order=CP-261212-ABCDE;user=7");
        try (PDDocument d = Loader.loadPDF(out)) {
            assertEquals(3, d.getNumberOfPages());
            String text = new PDFTextStripper().getText(d);
            assertEquals(3, text.split("Order CP-261212-ABCDE", -1).length - 1, "footer on every page");
            assertTrue(text.contains("Licensed to ravi@example.com"));
            assertEquals("order=CP-261212-ABCDE;user=7", d.getDocumentInformation().getKeywords());
        }
    }

    @Test
    void replacesCharactersTheBasicFontCannotDraw() {
        assertEquals("a-b ?", PdfStamper.safe("a·b ₹"));
    }
}
