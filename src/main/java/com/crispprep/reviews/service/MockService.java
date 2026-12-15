package com.crispprep.reviews.service;

import com.crispprep.reviews.entity.MockAttempt;
import com.crispprep.reviews.entity.MockTest;
import com.crispprep.reviews.entity.User;
import com.crispprep.reviews.repository.MockAttemptRepository;
import com.crispprep.reviews.repository.MockTestRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Online mock tests: checking an uploaded paper, starting/saving/submitting an attempt, scoring and ranking.
 * Answers and explanations are sent to the browser only after the attempt is submitted.
 */
@Service
public class MockService {

    public record Question(String q, List<String> o, int a, String x, String t) { }
    public record Paper(String id, String title, String product, int minutes, double negative, List<Question> questions) { }
    public record Score(int right, int wrong, int skipped, int scoreMilli) {
        public double score() { return scoreMilli / 1000.0; }
    }

    /** A late submit (slow network, closed laptop) is still accepted this long after the timer ends. */
    public static final Duration GRACE = Duration.ofMinutes(2);
    public static final int MAX_QUESTIONS = 200;

    private static final ObjectMapper JSON = JsonMapper.builder().build();
    private final MockTestRepository tests;
    private final MockAttemptRepository attempts;
    private final ShopService shop;
    private final ShopCatalog catalog;
    private final Map<String, Map.Entry<Instant, Paper>> cache = new ConcurrentHashMap<>();

    public MockService(MockTestRepository tests, MockAttemptRepository attempts, ShopService shop, ShopCatalog catalog) {
        this.tests = tests;
        this.attempts = attempts;
        this.shop = shop;
        this.catalog = catalog;
    }

    // ---------- the paper ----------

    private static ResponseStatusException bad(String msg) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, msg); }

    /** Parses and checks an uploaded mock JSON; any problem is a 400 that says exactly what to fix. */
    public static Paper parse(byte[] data) {
        JsonNode n;
        try { n = JSON.readTree(data); } catch (Exception e) { throw bad("That file is not valid JSON."); }
        String id = text(n, "id"), title = text(n, "title"), product = text(n, "product");
        if (!id.matches("[a-z0-9-]{2,40}")) throw bad("\"id\" must be 2-40 lowercase letters, digits or dashes.");
        if (title.isBlank() || title.length() > 160) throw bad("\"title\" is missing or longer than 160 characters.");
        if (!product.matches("[a-z0-9-]{2,60}")) throw bad("\"product\" must be the e-book id from ebooks.json.");
        int minutes = n.path("minutes").asInt(0);
        if (minutes < 1 || minutes > 300) throw bad("\"minutes\" must be between 1 and 300.");
        double negative = n.path("negative").asDouble(-1);
        if (negative < 0 || negative > 1) throw bad("\"negative\" must be between 0 and 1 (for example 0.3333).");
        JsonNode qs = n.path("questions");
        if (!qs.isArray() || qs.isEmpty() || qs.size() > MAX_QUESTIONS) throw bad("\"questions\" must have 1 to " + MAX_QUESTIONS + " questions.");
        List<Question> out = new ArrayList<>();
        int i = 0;
        for (JsonNode q : qs) {
            i++;
            String text = text(q, "q");
            List<String> o = new ArrayList<>();
            q.path("o").forEach(v -> o.add(v.asString().trim()));
            int a = q.path("a").asInt(-1);
            if (text.isBlank() || text.length() > 600) throw bad("Question " + i + ": the question text is missing or too long.");
            if (o.size() < 2 || o.size() > 6 || o.stream().anyMatch(String::isBlank) || new HashSet<>(o).size() != o.size())
                throw bad("Question " + i + ": needs 2 to 6 different, non-empty options.");
            if (a < 0 || a >= o.size()) throw bad("Question " + i + ": \"a\" must be the index (0 = first option) of the right answer.");
            out.add(new Question(text, List.copyOf(o), a, text(q, "x"), text(q, "t")));
        }
        return new Paper(id, title, product, minutes, negative, List.copyOf(out));
    }

    private static String text(JsonNode n, String k) { return n.path(k).isString() ? n.path(k).asString().trim() : ""; }

    public Paper paper(MockTest t) {
        Map.Entry<Instant, Paper> c = cache.get(t.getId());
        if (c != null && c.getKey().equals(t.getUpdatedAt())) return c.getValue();
        Paper p = parse(t.getJson());
        cache.put(t.getId(), Map.entry(t.getUpdatedAt(), p));
        return p;
    }

    public MockTest test(String id) {
        return tests.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This mock test is not available yet."));
    }

    // ---------- who may take it ----------

    /** Bought the e-book (directly, or a bundle that contains all its files) or is an admin. */
    public boolean canTake(User u, String productId) {
        if (u.getRole() == User.Role.ADMIN) return true;
        if (shop.paidOrders(u.getId()).stream().anyMatch(o -> productId.equals(o.getProductId()))) return true;
        return catalog.book(productId).map(b -> shop.ownsAll(u.getId(), b)).orElse(false);
    }

    private void requireAccess(User u, MockTest t) {
        if (!canTake(u, t.getProductId())) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Buy the e-book to unlock this mock test.");
    }

    // ---------- scoring ----------

    public static int[] decode(String s, int n) {
        int[] a = new int[n];
        Arrays.fill(a, -1);
        if (s == null || s.isBlank()) return a;
        String[] parts = s.split(",");
        for (int i = 0; i < Math.min(n, parts.length); i++) {
            try { a[i] = Integer.parseInt(parts[i].trim()); } catch (NumberFormatException e) { a[i] = -1; }
        }
        return a;
    }

    public static String encode(List<Integer> answers, Paper p) {
        if (answers == null || answers.size() != p.questions().size()) throw bad("Send exactly one answer per question (-1 for not answered).");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < answers.size(); i++) {
            Integer v = answers.get(i);
            int x = v == null ? -1 : v;
            if (x < -1 || x >= p.questions().get(i).o().size()) throw bad("Answer " + (i + 1) + " is not one of the options.");
            if (i > 0) sb.append(',');
            sb.append(x);
        }
        return sb.toString();
    }

    public static Score score(Paper p, int[] answers) {
        int right = 0, wrong = 0, skipped = 0;
        for (int i = 0; i < p.questions().size(); i++) {
            int x = answers[i];
            if (x < 0) skipped++;
            else if (x == p.questions().get(i).a()) right++;
            else wrong++;
        }
        long milli = Math.round(right * 1000.0 - wrong * p.negative() * 1000.0);
        return new Score(right, wrong, skipped, (int) milli);
    }

    // ---------- attempts ----------

    /** Starts a sitting, or resumes the one still running. A sitting whose time ran out is submitted as it stands. */
    @Transactional
    public MockAttempt start(User u, MockTest t) {
        requireAccess(u, t);
        Paper p = paper(t);
        Optional<MockAttempt> open = attempts.findFirstByUserIdAndMockIdAndSubmittedAtIsNullOrderByStartedAtDesc(u.getId(), t.getId());
        if (open.isPresent()) {
            MockAttempt a = open.get();
            if (Instant.now().isBefore(a.getEndsAt())) return a;
            finish(a, p, a.getEndsAt());
        }
        return attempts.save(new MockAttempt(u.getId(), t.getId(), p.minutes()));
    }

    /** Autosave while the test runs (so a refresh or a dropped connection loses nothing). */
    // Keep the time-up auto-submit even though we answer with a 409.
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public MockAttempt save(User u, MockTest t, List<Integer> answers, String marked) {
        Paper p = paper(t);
        MockAttempt a = running(u, t);
        a.save(encode(answers, p), cleanMarked(marked, p));
        return attempts.save(a);
    }

    // Keep the time-up auto-submit even though we answer with a 409.
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public MockAttempt submit(User u, MockTest t, List<Integer> answers) {
        requireAccess(u, t);
        Paper p = paper(t);
        MockAttempt a = running(u, t);
        a.save(encode(answers, p), a.getMarked());
        finish(a, p, Instant.now());
        return attempts.save(a);
    }

    private MockAttempt running(User u, MockTest t) {
        MockAttempt a = attempts.findFirstByUserIdAndMockIdAndSubmittedAtIsNullOrderByStartedAtDesc(u.getId(), t.getId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "This test is not running. Start it again from the Mocks page."));
        if (Instant.now().isAfter(a.getEndsAt().plus(GRACE))) {
            finish(a, paper(t), a.getEndsAt());
            attempts.save(a);
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Time is up. Your saved answers were submitted.");
        }
        return a;
    }

    private void finish(MockAttempt a, Paper p, Instant at) {
        Score s = score(p, decode(a.getAnswers(), p.questions().size()));
        int max = p.minutes() * 60;
        int secs = (int) Math.max(1, Math.min(max, Duration.between(a.getStartedAt(), at).getSeconds()));
        boolean first = attempts.findFirstByUserIdAndMockIdAndRankedTrue(a.getUserId(), a.getMockId()).isEmpty();
        a.finish(s.right(), s.wrong(), s.skipped(), s.scoreMilli(), secs, first, at);
    }

    private static String cleanMarked(String m, Paper p) {
        if (m == null) return "";
        String s = m.replaceAll("[^01]", "");
        return s.length() > p.questions().size() ? s.substring(0, p.questions().size()) : s;
    }

    // ---------- views ----------

    /** What the exam screen needs: questions and options only (no answers, no explanations). */
    public Map<String, Object> sitting(MockAttempt a, Paper p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id()); m.put("title", p.title()); m.put("minutes", p.minutes()); m.put("negative", p.negative());
        m.put("startedAt", a.getStartedAt().toEpochMilli()); m.put("endsAt", a.getEndsAt().toEpochMilli()); m.put("now", Instant.now().toEpochMilli());
        m.put("questions", p.questions().stream().map(q -> Map.of("q", q.q(), "o", q.o(), "t", q.t())).toList());
        m.put("answers", Arrays.stream(decode(a.getAnswers(), p.questions().size())).boxed().toList());
        m.put("marked", a.getMarked());
        return m;
    }

    /** The result screen: score, rank among everyone's first attempt, topic-wise split and the full answer review. */
    public Map<String, Object> result(MockAttempt a, Paper p) {
        int n = p.questions().size();
        int[] yours = decode(a.getAnswers(), n);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id()); m.put("title", p.title()); m.put("total", n); m.put("negative", p.negative()); m.put("minutes", p.minutes());
        m.put("score", a.getScoreMilli() / 1000.0); m.put("right", a.getRight()); m.put("wrong", a.getWrong()); m.put("skipped", a.getSkipped());
        m.put("seconds", a.getSeconds()); m.put("submittedAt", a.getSubmittedAt().toEpochMilli()); m.put("ranked", a.isRanked());
        long ahead = attempts.countAhead(p.id(), a.getScoreMilli(), a.getSeconds());
        long of = attempts.countByMockIdAndRankedTrue(p.id());
        if (!a.isRanked()) of += 1;   // a practice re-take: "where you would stand"
        m.put("rank", ahead + 1); m.put("of", of);
        m.put("percentile", of <= 1 ? 100.0 : Math.round(1000.0 * (of - ahead - 1) / (of - 1)) / 10.0);
        Integer top = attempts.topScore(p.id());
        Double avg = attempts.averageScore(p.id());
        m.put("topScore", top == null ? a.getScoreMilli() / 1000.0 : Math.max(top, a.getScoreMilli()) / 1000.0);
        m.put("averageScore", avg == null ? a.getScoreMilli() / 1000.0 : Math.round(avg) / 1000.0);
        Map<String, int[]> topics = new LinkedHashMap<>();   // topic -> right, wrong, skipped
        List<Map<String, Object>> review = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Question q = p.questions().get(i);
            int[] t = topics.computeIfAbsent(q.t().isBlank() ? "General" : q.t(), k -> new int[3]);
            t[yours[i] < 0 ? 2 : yours[i] == q.a() ? 0 : 1]++;
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("q", q.q()); r.put("o", q.o()); r.put("a", q.a()); r.put("x", q.x()); r.put("t", q.t()); r.put("yours", yours[i]);
            review.add(r);
        }
        m.put("topics", topics.entrySet().stream().map(e -> Map.of("t", e.getKey(), "right", e.getValue()[0], "wrong", e.getValue()[1], "skipped", e.getValue()[2])).toList());
        m.put("review", review);
        return m;
    }
}
