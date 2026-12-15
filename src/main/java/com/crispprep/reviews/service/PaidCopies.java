package com.crispprep.reviews.service;

import com.crispprep.reviews.entity.PaidFile;
import com.crispprep.reviews.repository.PaidFileRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.IOException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Optional;

/** A buyer's own copy of a paid PDF: stamped with their email and order on every page (downloads and the order email). */
@Service
public class PaidCopies {

    private final PaidFileRepository files;
    private final PdfStamper stamper;
    private final ShopCatalog catalog;

    public PaidCopies(PaidFileRepository files, PdfStamper stamper, ShopCatalog catalog) {
        this.files = files; this.stamper = stamper; this.catalog = catalog;
    }

    /** Empty when the file hasn't been uploaded yet. Throws IOException when stamping fails. */
    @Transactional(readOnly = true)
    public Optional<byte[]> stamped(String key, String email, String receipt, Long userId) throws IOException {
        Optional<PaidFile> f = files.findById(key);
        if (f.isEmpty()) return Optional.empty();
        String date = ZonedDateTime.now(StreakService.IST).format(DateTimeFormatter.ofPattern("dd MMM yyyy"));
        return Optional.of(stamper.stamp(f.get().getData(), email,
                "Licensed to " + email + " - Order " + receipt + " - " + date + " - crispprep.in - Personal copy, sharing or reselling is not allowed.",
                "order=" + receipt + ";user=" + userId + ";file=" + key + ";at=" + Instant.now()));
    }

    /** "CrispPrep - Indian Polity Master PYQ Bank (610+ questions).pdf" -> a safe, readable file name. */
    public String fileName(String key) {
        String t = catalog.fileTitle(key).replaceAll("[^A-Za-z0-9&()+ -]", " ").replaceAll("\\s+", " ").trim();
        if (t.length() > 90) t = t.substring(0, 90).trim();
        return "CrispPrep - " + (t.isEmpty() ? key : t) + ".pdf";
    }
}
