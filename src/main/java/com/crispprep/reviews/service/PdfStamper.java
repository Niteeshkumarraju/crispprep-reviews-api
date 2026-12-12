package com.crispprep.reviews.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState;
import org.apache.pdfbox.util.Matrix;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/**
 * Puts the buyer's details on every page of a paid PDF: a small line at the bottom and a faint diagonal email across
 * the middle, plus a hidden mark (order and user id) in the file's properties, so a leaked copy can be traced.
 */
@Service
public class PdfStamper {

    private final Semaphore slots = new Semaphore(2);   // at most 2 PDFs in memory at once (small Render server)

    public byte[] stamp(byte[] pdf, String email, String footer, String hiddenMark) throws IOException {
        try {
            if (!slots.tryAcquire(45, TimeUnit.SECONDS)) throw new IOException("busy");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted");
        }
        try (PDDocument doc = Loader.loadPDF(pdf, "", null, null, IOUtils.createTempFileOnlyStreamCache())) {
            PDType1Font regular = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
            PDType1Font bold = new PDType1Font(Standard14Fonts.FontName.HELVETICA_BOLD);
            String mark = safe("Licensed to " + email);
            String foot = safe(footer);
            PDExtendedGraphicsState faint = new PDExtendedGraphicsState();
            faint.setNonStrokingAlphaConstant(0.08f);
            for (PDPage page : doc.getPages()) {
                PDRectangle box = page.getCropBox();
                float w = box.getWidth(), h = box.getHeight(), x0 = box.getLowerLeftX(), y0 = box.getLowerLeftY();
                try (PDPageContentStream cs = new PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true)) {
                    // bottom line
                    float size = 6.5f;
                    String line = fit(foot, regular, size, w - 24);
                    cs.beginText();
                    cs.setFont(regular, size);
                    cs.setNonStrokingColor(0.42f, 0.42f, 0.42f);
                    cs.newLineAtOffset(x0 + 12, y0 + 6);
                    cs.showText(line);
                    cs.endText();
                    // diagonal email
                    double angle = Math.atan2(h, w);
                    float diag = (float) Math.hypot(w, h);
                    float big = Math.min(40f, diag * 0.8f / Math.max(1f, bold.getStringWidth(mark) / 1000f));
                    float tw = bold.getStringWidth(mark) / 1000f * big;
                    cs.saveGraphicsState();
                    cs.setGraphicsStateParameters(faint);
                    cs.setNonStrokingColor(0.1f, 0.1f, 0.1f);
                    cs.beginText();
                    cs.setFont(bold, big);
                    float cx = x0 + w / 2, cy = y0 + h / 2;
                    float sx = cx - (float) (Math.cos(angle) * tw / 2), sy = cy - (float) (Math.sin(angle) * tw / 2);
                    cs.setTextMatrix(Matrix.getRotateInstance(angle, sx, sy));
                    cs.showText(mark);
                    cs.endText();
                    cs.restoreGraphicsState();
                }
            }
            PDDocumentInformation info = doc.getDocumentInformation();
            info.setSubject(mark);
            info.setKeywords(safe(hiddenMark));
            info.setCustomMetadataValue("CrispPrepLicense", safe(hiddenMark));
            ByteArrayOutputStream out = new ByteArrayOutputStream(pdf.length + 64 * 1024);
            doc.save(out);
            return out.toByteArray();
        } finally {
            slots.release();
        }
    }

    /** The built-in PDF fonts only know basic Latin characters. */
    static String safe(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : (s == null ? "" : s).toCharArray()) b.append(c >= 32 && c < 127 ? c : (c == '·' ? '-' : '?'));
        return b.toString();
    }

    private static String fit(String s, PDType1Font f, float size, float max) throws IOException {
        while (s.length() > 10 && f.getStringWidth(s) / 1000f * size > max) s = s.substring(0, s.length() - 4) + "...";
        return s;
    }
}
