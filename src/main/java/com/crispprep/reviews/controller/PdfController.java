package com.crispprep.reviews.controller;

import com.crispprep.reviews.dto.RatingRequest;
import com.crispprep.reviews.dto.TopPdf;
import com.crispprep.reviews.entity.ActivityEvent;
import com.crispprep.reviews.entity.Pdf;
import com.crispprep.reviews.entity.Rating;
import com.crispprep.reviews.entity.User;
import com.crispprep.reviews.repository.PdfRepository;
import com.crispprep.reviews.repository.RatingRepository;
import com.crispprep.reviews.service.ActivityService;
import com.crispprep.reviews.service.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@RestController
@RequestMapping("/api/pdfs")
public class PdfController {

    private final PdfRepository pdfRepository;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.DataLoader dataLoader;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.service.EbookGate ebookGate;
    private final RatingRepository ratingRepository;
    private final CurrentUser currentUser;

    private final ActivityService activity;
    private final com.crispprep.reviews.repository.ReviewRepository reviewRepository;

    public PdfController(PdfRepository pdfRepository, RatingRepository ratingRepository, CurrentUser currentUser, ActivityService activity,
                         com.crispprep.reviews.repository.ReviewRepository reviewRepository) {
        this.activity = activity;
        this.reviewRepository = reviewRepository;
        this.pdfRepository = pdfRepository;
        this.ratingRepository = ratingRepository;
        this.currentUser = currentUser;
    }

    // Public, signed-out answers are kept in memory for 10 minutes (cleared when someone rates), so visitors
    // reading PDF pages don't wake the Neon database, which bills only while awake.
    private static final long TTL = 10 * 60_000L;
    private record Cached(Object value, long at) { boolean fresh() { return System.currentTimeMillis() - at < TTL; } }
    private final java.util.concurrent.ConcurrentHashMap<String, Cached> cache = new java.util.concurrent.ConcurrentHashMap<>();

    @SuppressWarnings("unchecked")
    private <T> T cached(String key, java.util.function.Supplier<T> load) {
        Cached c = cache.get(key);
        if (c != null && c.fresh()) return (T) c.value();
        T v = load.get();
        if (cache.size() > 2000) cache.clear();
        cache.put(key, new Cached(v, System.currentTimeMillis()));
        return v;
    }

    private Pdf findPdf(Long id) {
        return pdfRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "PDF not found"));
    }

    @GetMapping
    public List<Pdf> listPdfs() {
        return pdfRepository.findAll();
    }

    /** Rate a PDF as the logged-in user (needs a token). One rating per user per PDF; rating again changes it. */
    @PostMapping("/{id}/ratings")
    public ResponseEntity<Map<String, Object>> addRating(@PathVariable Long id, @Valid @RequestBody RatingRequest request,
                                                         @AuthenticationPrincipal Jwt jwt) {
        Pdf pdf = findPdf(id);
        User user = currentUser.from(jwt);
        ebookGate.check(pdf.getSlug(), user);   // paid e-books: buyers only
        Optional<Rating> old = ratingRepository.findByPdfIdAndUserId(id, user.getId());
        Rating saved;
        if (old.isPresent()) {
            old.get().changeStars(request.stars());
            saved = ratingRepository.save(old.get());
        } else {
            saved = ratingRepository.save(new Rating(pdf, user, request.stars()));
        }
        activity.record(ActivityEvent.Type.RATE, user.getId(), pdf.getSlug(), String.valueOf(saved.getStars()));
        cache.clear();
        Map<String, Object> out = summary(id, jwt);
        out.put("myRating", saved.getStars());
        return ResponseEntity.status(old.isPresent() ? HttpStatus.OK : HttpStatus.CREATED).body(out);
    }

    /** Public: average + count for every rated PDF, by slug, e.g. {"Polity-Day-02-Preamble": {"average": 4.5, "count": 2}}. */
    @GetMapping("/ratings")
    public Map<String, Object> allRatings() {
        return cached("ratings", this::loadRatings);
    }

    private Map<String, Object> loadRatings() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (RatingRepository.SlugRating r : ratingRepository.allBySlug()) {
            out.put(r.getSlug(), Map.of("average", Math.round(r.getAverage() * 10) / 10.0, "count", r.getRatings()));
        }
        return out;
    }

    /** Public: average rating and count. With a token, also returns the caller's own rating. */
    @GetMapping("/{id}/summary")
    public Map<String, Object> summary(@PathVariable Long id, @AuthenticationPrincipal Jwt jwt) {
        Pdf pdf = findPdf(id);
        Double avg = ratingRepository.averageForPdf(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("pdfId", id);
        out.put("title", pdf.getTitle());
        out.put("average", avg == null ? 0.0 : Math.round(avg * 100) / 100.0);
        out.put("count", ratingRepository.countByPdfId(id));
        boolean ebook = com.crispprep.reviews.service.EbookGate.isEbook(pdf.getSlug());
        out.put("buyersOnly", ebook);
        if (jwt != null) {
            if (ebook) out.put("canRate", ebookGate.bought(pdf.getSlug(), currentUser.from(jwt)));
            out.put("myRating", ratingRepository.findByPdfIdAndUserId(id, Long.valueOf(jwt.getSubject()))
                    .map(Rating::getStars).orElse(null));
            out.put("myReview", reviewRepository.findByPdfIdAndUserId(id, Long.valueOf(jwt.getSubject()))
                    .map(r -> Map.<String, Object>of("text", r.getText(), "approved", r.isApproved())).orElse(null));
        }
        return out;
    }

    /** Same as summary, looked up by the website's slug (what the PDF pages know). */
    @GetMapping("/slug/{slug}/summary")
    public Map<String, Object> summaryBySlug(@PathVariable String slug, @AuthenticationPrincipal Jwt jwt) {
        if (jwt == null) return new LinkedHashMap<>(cached("summary:" + slug, () -> loadSummaryBySlug(slug, null)));
        return loadSummaryBySlug(slug, jwt);
    }

    private Map<String, Object> loadSummaryBySlug(String slug, Jwt jwt) {
        Pdf pdf = pdfRepository.findBySlug(slug)
                .or(() -> dataLoader.syncIfStale() ? pdfRepository.findBySlug(slug) : Optional.empty())   // a PDF added since the last sync
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "PDF not found"));
        Map<String, Object> out = summary(pdf.getId(), jwt);
        out.put("slug", slug);
        return out;
    }

    @GetMapping("/top")
    public List<TopPdf> topRated() {
        return cached("top", ratingRepository::findTopRated);
    }
}
