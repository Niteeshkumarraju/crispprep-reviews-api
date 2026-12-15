package com.crispprep.reviews.controller;

import com.crispprep.reviews.entity.AdminAction;
import com.crispprep.reviews.entity.PaidFile;
import com.crispprep.reviews.entity.ShopOrder;
import com.crispprep.reviews.entity.User;
import com.crispprep.reviews.repository.AdminActionRepository;
import com.crispprep.reviews.repository.PaidFileRepository;
import com.crispprep.reviews.repository.ShopOrderRepository;
import com.crispprep.reviews.service.AdminGuard;
import com.crispprep.reviews.service.Razorpay;
import com.crispprep.reviews.service.ShopCatalog;
import com.crispprep.reviews.service.StreakService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.Instant;
import java.util.*;

/** Admin: upload the paid PDFs, and see sales. Refunds are done in the Razorpay dashboard (the webhook records them). */
@RestController
@RequestMapping("/api/admin/shop")
public class AdminShopController {

    private final AdminGuard guard;
    private final Razorpay razorpay;
    private final ShopCatalog catalog;
    private final PaidFileRepository files;
    private final ShopOrderRepository orders;
    private final AdminActionRepository actions;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.service.OrderMails mails;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.service.MailService mailService;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.repository.PaidDownloadRepository downloads;
    @org.springframework.beans.factory.annotation.Autowired private com.crispprep.reviews.service.ShopService shopService;

    public AdminShopController(AdminGuard guard, Razorpay razorpay, ShopCatalog catalog, PaidFileRepository files,
                               ShopOrderRepository orders, AdminActionRepository actions) {
        this.guard = guard;
        this.razorpay = razorpay;
        this.catalog = catalog;
        this.files = files;
        this.orders = orders;
        this.actions = actions;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public Map<String, Object> overview(@AuthenticationPrincipal Jwt jwt) {
        guard.require(jwt);
        Map<String, PaidFileRepository.Info> info = new HashMap<>();
        files.listInfo().forEach(i -> info.put(i.getKey(), i));
        List<Map<String, Object>> fileRows = new ArrayList<>();
        catalog.filesWithBooks().forEach((key, books) -> {
            PaidFileRepository.Info f = info.get(key);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", key); m.put("title", catalog.fileTitle(key));
            m.put("books", books.stream().map(ShopCatalog.Book::title).toList());
            m.put("uploaded", f != null);
            m.put("fileName", f == null ? null : f.getFileName()); m.put("size", f == null ? null : f.getSize());
            m.put("updatedAt", f == null ? null : f.getUpdatedAt().toString());
            fileRows.add(m);
        });
        Map<String, ShopOrderRepository.ProductSales> sales = new HashMap<>();
        orders.salesByProduct().forEach(s -> sales.put(s.getProductId(), s));
        List<Map<String, Object>> products = new ArrayList<>();
        for (ShopCatalog.Book b : catalog.books()) {
            ShopOrderRepository.ProductSales s = sales.get(b.id());
            boolean ready = !b.fileKeys().isEmpty() && b.fileKeys().stream().allMatch(info::containsKey);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", b.id()); m.put("title", b.title()); m.put("price", b.price()); m.put("status", b.status());
            m.put("filesReady", ready); m.put("sales", s == null ? 0 : s.getN()); m.put("revenue", s == null || s.getPaise() == null ? 0 : s.getPaise() / 100.0);
            products.add(m);
        }
        List<Map<String, Object>> recent = orders.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 30)).stream().map(o -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("receipt", o.getReceipt()); m.put("email", o.getEmail()); m.put("product", o.getProductTitle());
            m.put("amount", o.getAmountPaise() / 100.0); m.put("status", o.getStatus().name());
            m.put("paymentId", o.getRzpPaymentId()); m.put("createdAt", o.getCreatedAt().toString());
            m.put("paidAt", o.getPaidAt() == null ? null : o.getPaidAt().toString());
            m.put("test", o.removable());
            // did the buyer download it? downloads of this book's files by this buyer (count + last time)
            java.util.Set<String> keys = catalog.book(o.getProductId()).map(b -> java.util.Set.copyOf(b.fileKeys())).orElse(java.util.Set.of());
            int n = 0; Instant last = null;
            if (o.getUserId() != null && !keys.isEmpty()) {
                for (var d : downloads.findByUserId(o.getUserId())) {
                    if (!keys.contains(d.getFileKey())) continue;
                    n += d.getCount();
                    if (d.getLastAt() != null && (last == null || d.getLastAt().isAfter(last))) last = d.getLastAt();
                }
            }
            m.put("downloads", n); m.put("lastDownloadAt", last == null ? null : last.toString());
            return m;
        }).toList();
        Instant today = StreakService.today().atStartOfDay(StreakService.IST).toInstant();
        Instant month = StreakService.today().withDayOfMonth(1).atStartOfDay(StreakService.IST).toInstant();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("enabled", razorpay.enabled()); out.put("mode", !razorpay.enabled() ? "off" : razorpay.testMode() ? "test" : "live");
        out.put("webhook", razorpay.webhookEnabled());
        out.put("email", mailService.enabled());
        out.put("today", Map.of("orders", orders.paidSince(today), "revenue", orders.paiseSince(today) / 100.0));
        out.put("month", Map.of("orders", orders.paidSince(month), "revenue", orders.paiseSince(month) / 100.0));
        out.put("allTime", Map.of("orders", orders.paidSince(Instant.EPOCH), "revenue", orders.paiseSince(Instant.EPOCH) / 100.0));
        out.put("files", fileRows); out.put("products", products); out.put("orders", recent);
        return out;
    }

    /**
     * A buyer says "I paid but didn't get it": ask Razorpay itself whether this order was paid. If Razorpay has a
     * captured payment, the order is marked paid (unlocking the book) and the buyer gets the email. Nothing is
     * ever marked paid on the admin's word alone.
     */
    @PostMapping("/orders/{receipt}/check")
    @Transactional
    public Map<String, Object> checkWithRazorpay(@PathVariable String receipt, @AuthenticationPrincipal Jwt jwt) {
        User admin = guard.require(jwt);
        ShopOrder o = orders.findByReceipt(receipt).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));
        if (o.getStatus() == ShopOrder.Status.PAID) return Map.of("status", "PAID", "message", "Already paid and unlocked. The buyer should sign in with " + o.getEmail() + " and open My Purchases.");
        if (!razorpay.enabled() || o.getRzpOrderId() == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "Razorpay is not set up for this order.");
        java.util.Optional<String> paid;
        try { paid = razorpay.capturedPayment(o.getRzpOrderId()); }
        catch (Exception e) { throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Could not reach Razorpay. Try again in a minute."); }
        if (paid.isEmpty()) return Map.of("status", o.getStatus().name(), "message", "Razorpay has no successful payment for this order. If money was debited, the bank returns it automatically in 5–7 working days.");
        shopService.markPaid(o.getRzpOrderId(), paid.get());
        mails.paid(o.getRzpOrderId());
        actions.save(new AdminAction(admin.getId(), o.getUserId(), "checked order " + receipt + " with Razorpay: paid " + paid.get()));
        return Map.of("status", "PAID", "message", "Razorpay confirms payment " + paid.get() + ". Unlocked: the buyer now sees it in My Purchases and got the email.");
    }

    /** A buyer used up their downloads without getting the file (e.g. Instagram's browser can't save files): give them back. */
    @PostMapping("/orders/{receipt}/reset-downloads")
    @Transactional
    public Map<String, Object> resetDownloads(@PathVariable String receipt, @AuthenticationPrincipal Jwt jwt) {
        User admin = guard.require(jwt);
        ShopOrder o = orders.findByReceipt(receipt).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));
        java.util.Set<String> keys = catalog.book(o.getProductId()).map(b -> java.util.Set.copyOf(b.fileKeys())).orElse(java.util.Set.of());
        int n = 0;
        for (var d : downloads.findByUserId(o.getUserId())) {
            if (keys.contains(d.getFileKey())) { d.reset(); downloads.save(d); n++; }
        }
        actions.save(new AdminAction(admin.getId(), o.getUserId(), "reset downloads for order " + receipt));
        return Map.of("reset", n, "message", "Done. The download count is back to 0 (buyers can download as often as they like). Ask them to download in Chrome, not inside Instagram.");
    }

    /** Remove a test-mode order (no real money). Live orders can't be removed: refund them in Razorpay instead. */
    @DeleteMapping("/orders/{receipt}")
    @Transactional
    public Map<String, Object> removeTestOrder(@PathVariable String receipt, @AuthenticationPrincipal Jwt jwt) {
        User admin = guard.require(jwt);
        ShopOrder o = orders.findByReceipt(receipt).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found."));
        if (!o.removable()) throw new ResponseStatusException(HttpStatus.CONFLICT, "This is a real (live) order, so it can't be removed. Refund it in the Razorpay dashboard instead.");
        orders.delete(o);
        actions.save(new AdminAction(admin.getId(), o.getUserId(), "removed test order " + receipt));
        return Map.of("removed", receipt);
    }

    @PostMapping("/files/{key}")
    @Transactional
    public Map<String, Object> upload(@PathVariable String key, @RequestParam("file") MultipartFile file, @AuthenticationPrincipal Jwt jwt) throws IOException {
        User admin = guard.require(jwt);
        if (!catalog.filesWithBooks().containsKey(key)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No e-book uses the file key '" + key + "'.");
        byte[] data = file.getBytes();
        if (data.length < 5 || data[0] != '%' || data[1] != 'P' || data[2] != 'D' || data[3] != 'F') {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That file is not a PDF.");
        }
        String name = Optional.ofNullable(file.getOriginalFilename()).orElse(key + ".pdf").replaceAll("[^A-Za-z0-9._-]", "-");
        if (name.length() > 150) name = name.substring(name.length() - 150);
        PaidFile f = files.findById(key).orElseGet(() -> new PaidFile(key));
        f.replace(name, data);
        files.save(f);
        actions.save(new AdminAction(admin.getId(), null, "uploaded paid file " + key + " (" + data.length / 1024 + " KB)"));
        return Map.of("key", key, "fileName", name, "size", data.length);
    }

    /** Sends a sample order confirmation to the admin's own email, to check delivery without a purchase. */
    @PostMapping("/test-email")
    public Map<String, Object> testEmail(@AuthenticationPrincipal Jwt jwt) {
        User admin = guard.require(jwt);
        if (!mailService.enabled()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Email is off: add RESEND_API_KEY on Render.");
        mails.sample(admin.getEmail(), admin.getName());
        return Map.of("sentTo", admin.getEmail());
    }
}
