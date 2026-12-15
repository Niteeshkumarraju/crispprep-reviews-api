package com.crispprep.reviews;

import com.crispprep.reviews.entity.Pdf;
import com.crispprep.reviews.repository.PdfRepository;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.CommandLineRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * At startup, every 15 minutes, and when the site asks about a PDF we don't know yet (at most once a minute),
 * copies the real PDF list from the website (resources.json) into the pdf table,
 * matched by slug, so ratings and reviews use the same PDFs students see on CrispPrep.
 * If the website can't be reached, the app still starts (and gets 3 sample PDFs on a brand-new database).
 */
@Component
public class DataLoader implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(DataLoader.class);

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Item(String file, String title, String subject) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record ResourcesFile(List<Item> items) { }

    private final PdfRepository pdfRepository;
    private final RestClient http;
    private final String sourceUrl;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private com.crispprep.reviews.service.ShopCatalog catalog;

    /** Paid e-books get a row too (slug "ebook-<id>"), so buyers can rate and review them. */
    private void syncEbooks() {
        if (catalog == null) return;
        for (var b : catalog.books()) {
            if (b.id() == null || b.title() == null || !b.live()) continue;
            String slug = com.crispprep.reviews.service.EbookGate.PREFIX + b.id();
            Pdf pdf = pdfRepository.findBySlug(slug).orElse(null);
            if (pdf == null) pdfRepository.save(new Pdf(slug, b.title(), "E-book"));
            else if (!b.title().equals(pdf.getTitle())) { pdf.update(b.title(), "E-book"); pdfRepository.save(pdf); }
        }
    }

    public DataLoader(PdfRepository pdfRepository, @Value("${app.pdf-source-url:}") String sourceUrl) {
        this.pdfRepository = pdfRepository;
        this.http = RestClient.create();
        this.sourceUrl = sourceUrl;
    }

    private volatile long lastSync = 0;
    private volatile int lastHash = 0;   // the list we last wrote to the database: an unchanged list never touches it (Neon sleeps)

    @Override
    public void run(String... args) {
        if (!sync() && pdfRepository.count() == 0) {
            pdfRepository.save(new Pdf("Simplification & Approximation", "Quant"));
            pdfRepository.save(new Pdf("Seating Arrangement", "Reasoning"));
            pdfRepository.save(new Pdf("Polity Day 6: President & VP", "Polity"));
        }
    }

    /** New PDFs go live on the website without restarting this API, so pick them up regularly. */
    @Scheduled(initialDelay = 15 * 60 * 1000, fixedDelay = 15 * 60 * 1000)
    public void scheduledSync() { sync(); }

    /** Called when a PDF page asks about a slug we don't have. Returns true if a sync ran. Throttled to once a minute. */
    public boolean syncIfStale() {
        if (System.currentTimeMillis() - lastSync < 60_000) return false;
        return sync();
    }

    /** Returns true when the website's list was read. */
    public synchronized boolean sync() {
        lastSync = System.currentTimeMillis();
        try {
            if (!sourceUrl.isBlank()) {
                ResourcesFile f = http.get().uri(sourceUrl).retrieve().body(ResourcesFile.class);
                int hash = java.util.Objects.hash(f, catalog == null ? null : catalog.books());   // a new e-book also counts as a change
                if (hash == lastHash && lastHash != 0) return true;
                int added = 0, updated = 0;
                for (Item it : f == null || f.items() == null ? List.<Item>of() : f.items()) {
                    if (it.file() == null || !it.file().endsWith(".pdf") || it.title() == null) continue;
                    String slug = it.file().substring(0, it.file().length() - 4);
                    Pdf pdf = pdfRepository.findBySlug(slug).orElse(null);
                    if (pdf == null) { pdfRepository.save(new Pdf(slug, it.title(), it.subject())); added++; }
                    else if (!it.title().equals(pdf.getTitle()) || (it.subject() != null && !it.subject().equals(pdf.getSubject()))) {
                        pdf.update(it.title(), it.subject()); pdfRepository.save(pdf); updated++;
                    }
                }
                syncEbooks();
                lastHash = hash;
                if (added + updated > 0) log.info("PDF sync from {}: {} added, {} updated", sourceUrl, added, updated);
                return true;
            }
        } catch (Exception e) {
            log.warn("PDF sync skipped ({}): {}", sourceUrl, e.getMessage());
        }
        return false;
    }
}
