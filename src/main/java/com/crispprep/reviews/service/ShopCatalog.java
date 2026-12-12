package com.crispprep.reviews.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.*;

/**
 * The paid e-books, read from the website's ebooks.json (the same file the E-Books page shows), so the price a buyer
 * sees is the price they are charged. Only books with status "live" can be bought. Cached for 5 minutes.
 */
@Service
public class ShopCatalog {

    private static final Logger log = LoggerFactory.getLogger(ShopCatalog.class);
    private static final long TTL_MS = 5 * 60 * 1000;

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Include(String title, String file, Integer pages, Boolean bonus) { }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Book(String id, String title, String subtitle, Integer price, String status, List<Include> includes) {
        public boolean live() { return "live".equals(status) && price != null && price > 0; }
        /** The private file keys this book unlocks. */
        public List<String> fileKeys() {
            return includes == null ? List.of() : includes.stream().map(Include::file).filter(Objects::nonNull).distinct().toList();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record EbooksFile(List<Book> items) { }

    private final RestClient http = RestClient.create();
    private final String sourceUrl;
    private volatile List<Book> books = List.of();
    private volatile long loadedAt = 0;

    public ShopCatalog(@Value("${app.ebooks-source-url:}") String sourceUrl) {
        this.sourceUrl = sourceUrl;
    }

    public List<Book> books() { return books(false); }

    public synchronized List<Book> books(boolean fresh) {
        if (!fresh && System.currentTimeMillis() - loadedAt < TTL_MS && !books.isEmpty()) return books;
        try {
            EbooksFile f = http.get().uri(sourceUrl).retrieve().body(EbooksFile.class);
            if (f != null && f.items() != null) { books = List.copyOf(f.items()); loadedAt = System.currentTimeMillis(); }
        } catch (Exception e) {
            log.warn("Could not read ebooks.json ({}): {}", sourceUrl, e.getMessage());   // keep the last good copy
        }
        return books;
    }

    public Optional<Book> book(String id) { return books().stream().filter(b -> b.id() != null && b.id().equals(id)).findFirst(); }

    /** Every file key any book refers to, with the books that include it (for the admin upload list). */
    public Map<String, List<Book>> filesWithBooks() {
        Map<String, List<Book>> m = new LinkedHashMap<>();
        for (Book b : books(true)) for (String k : b.fileKeys()) m.computeIfAbsent(k, x -> new ArrayList<>()).add(b);
        return m;
    }

    public String fileTitle(String key) {
        for (Book b : books()) if (b.includes() != null) for (Include i : b.includes()) if (key.equals(i.file())) return i.title();
        return key;
    }
}
