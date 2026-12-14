package com.crispprep.reviews.controller;

import com.crispprep.reviews.entity.PaidDownload;
import com.crispprep.reviews.entity.PaidFile;
import com.crispprep.reviews.entity.ShopOrder;
import com.crispprep.reviews.entity.User;
import com.crispprep.reviews.repository.PaidDownloadRepository;
import com.crispprep.reviews.repository.PaidFileRepository;
import com.crispprep.reviews.repository.ShopOrderRepository;
import com.crispprep.reviews.service.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Buying paid e-books with Razorpay, and downloading them (stamped with the buyer's email). */
@RestController
public class ShopController {

    private static final Logger log = LoggerFactory.getLogger(ShopController.class);
    public static final int DOWNLOAD_LIMIT = 5;            // per file, per buyer
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    public record OrderRequest(String productId) { }
    public record VerifyRequest(String orderId, String paymentId, String signature) { }

    private final CurrentUser currentUser;
    private final Razorpay razorpay;
    private final ShopCatalog catalog;
    private final ShopService shop;
    private final ShopOrderRepository orders;
    private final PaidFileRepository files;
    private final PaidDownloadRepository downloads;
    private final PdfStamper stamper;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.service.OrderMails mails;

    public ShopController(CurrentUser currentUser, Razorpay razorpay, ShopCatalog catalog, ShopService shop, ShopOrderRepository orders,
                          PaidFileRepository files, PaidDownloadRepository downloads, PdfStamper stamper) {
        this.currentUser = currentUser;
        this.razorpay = razorpay;
        this.catalog = catalog;
        this.shop = shop;
        this.orders = orders;
        this.files = files;
        this.downloads = downloads;
        this.stamper = stamper;
    }

    /** Public: is the shop on, and the key id the checkout needs (never the secret). */
    @GetMapping("/api/shop/config")
    public Map<String, Object> config() {
        return Map.of("enabled", razorpay.enabled(), "keyId", razorpay.enabled() ? razorpay.keyId() : "", "downloadLimit", DOWNLOAD_LIMIT);
    }

    /** What the signed-in user owns, and downloads used per file. */
    @GetMapping("/api/me/purchases")
    @Transactional(readOnly = true)
    public Map<String, Object> mine(@AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        Map<String, ShopOrder> owned = shop.ownedFiles(u.getId());
        Map<String, Integer> used = new HashMap<>();
        downloads.findByUserId(u.getId()).forEach(d -> used.put(d.getFileKey(), d.getCount()));
        Set<String> uploaded = new HashSet<>();
        files.listInfo().forEach(i -> uploaded.add(i.getKey()));
        boolean admin = u.getRole() == User.Role.ADMIN;
        List<Map<String, Object>> fileRows = new ArrayList<>();
        owned.forEach((k, o) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", k); m.put("title", catalog.fileTitle(k)); m.put("ready", uploaded.contains(k));
            m.put("used", used.getOrDefault(k, 0)); m.put("limit", admin ? null : DOWNLOAD_LIMIT); m.put("receipt", o.getReceipt());
            fileRows.add(m);
        });
        List<Map<String, Object>> orderRows = shop.paidOrders(u.getId()).stream().map(o -> Map.<String, Object>of(
                "receipt", o.getReceipt(), "productId", o.getProductId(), "productTitle", o.getProductTitle(),
                "amount", o.getAmountPaise() / 100.0, "paidAt", o.getPaidAt().toString())).toList();
        List<String> products = shop.paidOrders(u.getId()).stream().map(ShopOrder::getProductId).distinct().toList();
        return Map.of("products", products, "files", fileRows, "orders", orderRows);
    }

    /** Step 1: create a Razorpay order for a book. The amount comes from ebooks.json on the server, never from the browser. */
    @PostMapping("/api/shop/orders")
    @Transactional
    public Map<String, Object> order(@RequestBody OrderRequest req, @AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        if (!razorpay.enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Payments are not switched on yet. Please try again later.");
        ShopCatalog.Book book = catalog.book(req == null ? null : req.productId())
                .filter(ShopCatalog.Book::live)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This e-book is not on sale yet."));
        Set<String> uploaded = new HashSet<>();
        files.listInfo().forEach(i -> uploaded.add(i.getKey()));
        if (book.fileKeys().isEmpty() || !uploaded.containsAll(book.fileKeys())) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "This e-book is being prepared. Please check back soon.");
        }
        if (shop.ownsAll(u.getId(), book)) throw new ResponseStatusException(HttpStatus.CONFLICT, "You already own this e-book. Open My purchases to download it.");
        int paise = book.price() * 100;
        String receipt = shop.newReceipt();
        ShopOrder o = orders.save(new ShopOrder(receipt, u.getId(), u.getEmail(), book.id(), book.title(), paise));
        Razorpay.RzpOrder rzp;
        try {
            rzp = razorpay.createOrder(paise, receipt, Map.of("product", book.id(), "user", String.valueOf(u.getId()), "receipt", receipt));
        } catch (Exception e) {
            log.warn("Razorpay order failed for {}: {}", receipt, e.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not start the payment. Please try again in a minute.");
        }
        if (rzp == null || rzp.id() == null) throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not start the payment. Please try again in a minute.");
        o.attachRazorpayOrder(rzp.id(), razorpay.testMode());
        orders.save(o);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("orderId", rzp.id()); out.put("amount", paise); out.put("currency", "INR"); out.put("keyId", razorpay.keyId());
        out.put("receipt", receipt); out.put("productTitle", book.title()); out.put("name", u.getName()); out.put("email", u.getEmail());
        return out;
    }

    /** Step 2: checkout says the payment worked; check Razorpay's signature before unlocking anything. */
    @PostMapping("/api/shop/verify")
    public Map<String, Object> verify(@RequestBody VerifyRequest req, @AuthenticationPrincipal Jwt jwt) {
        User u = currentUser.from(jwt);
        if (req == null || !razorpay.validPayment(req.orderId(), req.paymentId(), req.signature())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "We could not confirm this payment. If money was taken, email support@crispprep.in with your payment ID.");
        }
        ShopOrder o = orders.findByRzpOrderId(req.orderId()).filter(x -> x.getUserId().equals(u.getId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));
        shop.markPaid(req.orderId(), req.paymentId());
        mails.paid(req.orderId());
        return Map.of("ok", true, "receipt", o.getReceipt(), "productId", o.getProductId());
    }

    /** Razorpay calls this too, so a purchase is saved even if the buyer closes the page right after paying. */
    @PostMapping("/api/shop/webhook")
    public ResponseEntity<String> webhook(@RequestBody byte[] body, @RequestHeader(value = "X-Razorpay-Signature", required = false) String sig) {
        if (!razorpay.validWebhook(body, sig)) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body("bad signature");
        try {
            JsonNode root = JSON.readTree(body);
            String event = root.path("event").asString("");
            JsonNode pay = root.path("payload").path("payment").path("entity");
            switch (event) {
                case "payment.captured", "order.paid" -> {
                    String orderId = pay.path("order_id").asString(root.path("payload").path("order").path("entity").path("id").asString(""));
                    if (!orderId.isEmpty()) { shop.markPaid(orderId, pay.path("id").asString(null)); mails.paid(orderId); }
                }
                case "payment.failed" -> orders.findByRzpOrderId(pay.path("order_id").asString("")).ifPresent(o -> { o.markFailed(); orders.save(o); });
                case "refund.processed", "refund.created" -> {
                    String paymentId = root.path("payload").path("refund").path("entity").path("payment_id").asString("");
                    orders.findFirstByRzpPaymentId(paymentId).ifPresent(o -> { o.markRefunded(); orders.save(o); mails.refunded(o); });
                }
                default -> { }
            }
        } catch (Exception e) {
            log.warn("Webhook not processed: {}", e.getMessage());
        }
        return ResponseEntity.ok("ok");
    }

    /** "CrispPrep - Indian Polity Master PYQ Bank (610+ questions).pdf" -> a safe, readable file name. */
    private String downloadName(String key) {
        String t = catalog.fileTitle(key).replaceAll("[^A-Za-z0-9&()+ -]", " ").replaceAll("\\s+", " ").trim();
        if (t.length() > 90) t = t.substring(0, 90).trim();
        return "CrispPrep - " + (t.isEmpty() ? key : t) + ".pdf";
    }

    /** The paid PDF, stamped for this buyer. */
    @GetMapping("/api/me/paid/{key}/file")
    @Transactional
    public ResponseEntity<byte[]> download(@PathVariable String key, @AuthenticationPrincipal Jwt jwt) throws IOException {
        User u = currentUser.from(jwt);
        boolean admin = u.getRole() == User.Role.ADMIN;
        ShopOrder o = shop.ownedFiles(u.getId()).get(key);
        if (o == null && !admin) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Buy this e-book to download it.");
        PaidFile f = files.findById(key).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This file is being prepared. Please check back soon or email support@crispprep.in."));
        PaidDownload d = downloads.findByUserIdAndFileKey(u.getId(), key).orElseGet(() -> new PaidDownload(u.getId(), key));
        if (!admin && d.getCount() >= DOWNLOAD_LIMIT) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "You have used all " + DOWNLOAD_LIMIT + " downloads of this file. Email support@crispprep.in if you need it again.");
        }
        String receipt = o == null ? "ADMIN" : o.getReceipt();
        String date = ZonedDateTime.now(StreakService.IST).format(DateTimeFormatter.ofPattern("dd MMM yyyy"));
        byte[] out;
        try {
            out = stamper.stamp(f.getData(), u.getEmail(),
                    "Licensed to " + u.getEmail() + " - Order " + receipt + " - " + date + " - crispprep.in - Personal copy, sharing or reselling is not allowed.",
                    "order=" + receipt + ";user=" + u.getId() + ";file=" + key + ";at=" + Instant.now());
        } catch (IOException e) {
            log.warn("Stamping {} failed: {}", key, e.getMessage());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "The server is busy. Please try again in a minute.");
        }
        d.add();
        downloads.save(d);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(downloadName(key)).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Downloads-Left", admin ? "unlimited" : String.valueOf(DOWNLOAD_LIMIT - d.getCount()))
                .body(out);
    }
}
