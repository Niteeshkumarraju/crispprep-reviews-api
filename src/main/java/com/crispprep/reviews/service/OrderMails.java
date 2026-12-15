package com.crispprep.reviews.service;

import com.crispprep.reviews.entity.ShopOrder;
import com.crispprep.reviews.repository.ShopOrderRepository;
import com.crispprep.reviews.repository.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** The order emails: confirmation + receipt to the buyer, a sale alert to the owner, and a refund notice. Each is sent once. */
@Service
public class OrderMails {

    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH).withZone(StreakService.IST);
    private final ShopOrderRepository orders;
    private final UserRepository users;
    private final MailService mail;
    private final String owner, site;

    @org.springframework.beans.factory.annotation.Autowired(required = false) private PaidCopies copies;
    @org.springframework.beans.factory.annotation.Autowired(required = false) private ShopCatalog catalog;
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(OrderMails.class);
    /** Resend allows 40 MB per email after base64 (+33%): keep the PDFs well under that, else just link to My Purchases. */
    static final long MAX_ATTACH = 25L * 1024 * 1024;

    public OrderMails(ShopOrderRepository orders, UserRepository users, MailService mail,
                      @Value("${app.mail.owner:${app.admin-email:}}") String owner,
                      @Value("${app.site-url:https://crispprep.in}") String site) {
        this.orders = orders; this.users = users; this.mail = mail; this.owner = owner; this.site = site;
    }

    /** After a payment is confirmed (checkout or webhook, whichever is first; the second call does nothing). */
    public void paid(String rzpOrderId) {
        orders.findByRzpOrderId(rzpOrderId).ifPresent(o -> {
            if (o.getStatus() != ShopOrder.Status.PAID || orders.claimPaidMail(o.getId(), Instant.now()) != 1) return;
            String test = Boolean.TRUE.equals(o.getTestMode()) ? "[TEST] " : "";
            String name = users.findById(o.getUserId()).map(u -> u.getName()).filter(n -> n != null && !n.isBlank())
                    .map(n -> n.trim().split("\\s+")[0]).orElse("there");
            // the buyer's stamped PDF goes with the email, made in the background so the checkout isn't kept waiting
            Thread.startVirtualThread(() -> {
                java.util.List<MailService.Attachment> files = attachments(o);
                mail.send(o.getEmail(), test + "Your CrispPrep order is confirmed: " + o.getProductTitle(),
                        buyerHtml(o, name, !files.isEmpty()), buyerText(o, name, !files.isEmpty()), files);
            });
            if (owner != null && !owner.isBlank()) {
                mail.send(owner.split(",")[0].trim(), test + "🎉 New sale: " + rupees(o) + " · " + o.getProductTitle(),
                        page("New sale 🎉", "<p style=\"margin:0 0 14px\">Someone just bought <b>" + h(o.getProductTitle()) + "</b>.</p>" + table(o)
                                + button(site + "/admin#shop", "Open Admin → Shop")),
                        "New sale: " + o.getProductTitle() + " · " + rupees(o) + " · Order " + o.getReceipt() + "\n" + site + "/admin#shop");
            }
        });
    }

    /** The book's files, each stamped for this buyer; empty (email still goes) if anything is missing or too big. */
    java.util.List<MailService.Attachment> attachments(ShopOrder o) {
        if (copies == null || catalog == null) return java.util.List.of();
        try {
            java.util.List<String> keys = catalog.book(o.getProductId()).map(ShopCatalog.Book::fileKeys).orElse(java.util.List.of());
            java.util.List<MailService.Attachment> out = new java.util.ArrayList<>();
            long total = 0;
            for (String k : keys) {
                java.util.Optional<byte[]> pdf = copies.stamped(k, o.getEmail(), o.getReceipt(), o.getUserId());
                if (pdf.isEmpty()) return java.util.List.of();             // a file not uploaded yet: link only
                total += pdf.get().length;
                if (total > MAX_ATTACH) return java.util.List.of();        // too big for email: link only
                out.add(new MailService.Attachment(copies.fileName(k), pdf.get()));
            }
            return out;
        } catch (Exception e) {
            log.warn("Order {}: PDF not attached ({})", o.getReceipt(), e.getMessage());
            return java.util.List.of();
        }
    }

    /** A sample confirmation (made-up order, nothing saved) so the admin can check that emails arrive. */
    public void sample(String to, String name) {
        ShopOrder o = new ShopOrder("CP-SAMPLE-00000", 0L, to, "sample", "Sample E-book (test email)", 9900);
        o.markPaid("pay_SAMPLE");
        String first = name == null || name.isBlank() ? "there" : name.trim().split("\\s+")[0];
        mail.send(to, "[TEST] Your CrispPrep order is confirmed: Sample E-book", buyerHtml(o, first, false), buyerText(o, first, false));
    }

    /** After Razorpay reports a refund. */
    public void refunded(ShopOrder o) {
        if (o.getStatus() != ShopOrder.Status.REFUNDED || orders.claimRefundMail(o.getId(), Instant.now()) != 1) return;
        String body = "<p style=\"margin:0 0 14px\">Your refund for <b>" + h(o.getProductTitle()) + "</b> (order " + h(o.getReceipt()) + ", "
                + rupees(o) + ") has been processed.</p><p style=\"margin:0 0 14px\">It goes back to the same UPI, card or bank account you paid with, "
                + "usually within 5–7 working days. Access to the e-book has been removed from your account.</p>"
                + "<p style=\"margin:0\">Questions? Just reply to this email.</p>";
        mail.send(o.getEmail(), "Your CrispPrep refund is processed: " + o.getReceipt(), page("Refund processed", body),
                "Your refund for " + o.getProductTitle() + " (order " + o.getReceipt() + ", " + rupees(o) + ") has been processed. "
                        + "It reaches your original payment method in 5-7 working days. Questions? Reply to this email.");
    }

    // ---- content

    private String buyerHtml(ShopOrder o, String name, boolean attached) {
        String body = "<p style=\"margin:0 0 14px\">Hi " + h(name) + ",</p>"
                + "<p style=\"margin:0 0 14px\">Thank you for your purchase! " + (attached
                        ? "<b>Your e-book PDF is attached to this email</b> 📎 and is also saved in your CrispPrep account.</p>"
                        : "Your e-book is ready in your CrispPrep account.</p>")
                + table(o)
                + button(site + "/account#purchases", attached ? "⬇ Download again anytime" : "⬇ Download your e-book")
                + "<p style=\"margin:0 0 10px;font-size:13.5px;color:#4b5563\">Sign in with this email (" + h(o.getEmail()) + ") to download it again, as often as you like. "
                + "Tip: open the link in Chrome or Safari, not inside Instagram. Your copy is marked with your email: please don't share it.</p>"
                + "<p style=\"margin:0;font-size:13.5px;color:#4b5563\">Need help? Just reply to this email or write to support@crispprep.in "
                + "with your order number.</p>";
        return page("Order confirmed ✅", body);
    }

    private String buyerText(ShopOrder o, String name, boolean attached) {
        return "Hi " + name + ",\n\nThank you for your purchase! " + (attached ? "Your e-book PDF is attached to this email, and it" : "Your e-book")
                + " is ready in your CrispPrep account.\n\n"
                + "Product: " + o.getProductTitle() + "\nOrder: " + o.getReceipt() + "\nAmount paid: " + rupees(o)
                + "\nPayment ID: " + nz(o.getRzpPaymentId()) + "\nDate: " + when(o) + "\n\n"
                + "Download: " + site + "/account#purchases\n(Sign in with " + o.getEmail() + " to download it again anytime. Open the link in Chrome or Safari, not inside Instagram.)\n\n"
                + "Need help? Reply to this email or write to support@crispprep.in.\n\nCrispPrep · crispprep.in";
    }

    private String table(ShopOrder o) {
        String td = "padding:8px 10px;border-bottom:1px solid #eee;font-size:14px;";
        return "<table role=\"presentation\" style=\"width:100%;border-collapse:collapse;margin:0 0 18px;background:#fafafa;border-radius:10px\">"
                + row(td, "Product", "<b>" + h(o.getProductTitle()) + "</b>") + row(td, "Order", h(o.getReceipt()))
                + row(td, "Amount paid", "<b>" + rupees(o) + "</b>") + row(td, "Payment ID", h(nz(o.getRzpPaymentId())))
                + row(td, "Date", h(when(o))) + "</table>";
    }

    private static String row(String td, String k, String v) {
        return "<tr><td style=\"" + td + "color:#6b7280;width:38%\">" + k + "</td><td style=\"" + td + "\">" + v + "</td></tr>";
    }

    private static String button(String href, String label) {
        return "<p style=\"margin:0 0 18px\"><a href=\"" + h(href) + "\" style=\"display:inline-block;background:#FBBF24;color:#111827;"
                + "font-weight:700;text-decoration:none;padding:12px 20px;border-radius:10px\">" + h(label) + "</a></p>";
    }

    private String page(String title, String body) {
        return "<!doctype html><html><body style=\"margin:0;background:#f3f4f6;font-family:Arial,Helvetica,sans-serif;color:#111827\">"
                + "<div style=\"max-width:560px;margin:0 auto;padding:24px 14px\">"
                + "<div style=\"background:#111827;color:#fff;border-radius:14px 14px 0 0;padding:16px 22px;font-size:20px;font-weight:700\">"
                + "Crisp<span style=\"color:#22C55E\">Prep</span></div>"
                + "<div style=\"background:#fff;border-radius:0 0 14px 14px;padding:22px\"><h1 style=\"font-size:20px;margin:0 0 14px\">" + h(title) + "</h1>"
                + body + "</div><p style=\"font-size:12px;color:#9ca3af;text-align:center;margin:14px 0 0\">CrispPrep · "
                + "<a href=\"" + h(site) + "\" style=\"color:#9ca3af\">crispprep.in</a> · Free notes for government exams</p></div></body></html>";
    }

    private static String rupees(ShopOrder o) {
        int p = o.getAmountPaise() == null ? 0 : o.getAmountPaise();
        return "₹" + (p % 100 == 0 ? String.valueOf(p / 100) : String.format(Locale.ENGLISH, "%.2f", p / 100.0));
    }
    private static String when(ShopOrder o) { return o.getPaidAt() == null ? "" : WHEN.format(o.getPaidAt()); }
    private static String nz(String s) { return s == null ? "" : s; }
    private static String h(String s) { return HtmlUtils.htmlEscape(s == null ? "" : s); }
}
