package com.crispprep.reviews.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Sends email through Resend (RESEND_API_KEY on Render). Sending happens in the background and never throws:
 * a failed email is logged, and the purchase itself is never affected (the product is always in the account).
 */
@Service
public class MailService {

    private static final Logger log = LoggerFactory.getLogger(MailService.class);
    private static final tools.jackson.databind.ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();

    private final String key, from, replyTo;
    private final RestClient http;
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    public MailService(@Value("${app.mail.resend-key:}") String key,
                       @Value("${app.mail.from:CrispPrep <orders@crispprep.in>}") String from,
                       @Value("${app.mail.reply-to:support@crispprep.in}") String replyTo,
                       @Value("${app.mail.api-base:https://api.resend.com}") String apiBase) {
        this.key = key == null ? "" : key.trim();
        this.from = from;
        this.replyTo = replyTo;
        this.http = RestClient.builder().baseUrl(apiBase).defaultHeader("Authorization", "Bearer " + this.key).build();
    }

    public boolean enabled() { return !key.isEmpty(); }

    /** A file attached to an email (Resend takes it base64-encoded). */
    public record Attachment(String filename, byte[] content) { }

    /** Queue one email; returns at once. */
    public void send(String to, String subject, String html, String text) { send(to, subject, html, text, List.of()); }

    /** Queue one email with attachments (Resend allows up to 40 MB per email, encoded). */
    public void send(String to, String subject, String html, String text, List<Attachment> attachments) {
        if (!enabled() || to == null || to.isBlank()) { log.info("Email not sent (mail off or no address): {}", subject); return; }
        pool.submit(() -> {
            for (int attempt = 1; attempt <= 3; attempt++) {
                try {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("from", from); m.put("to", List.of(to.trim())); m.put("reply_to", replyTo);
                    m.put("subject", subject); m.put("html", html); m.put("text", text);
                    if (attachments != null && !attachments.isEmpty()) {
                        m.put("attachments", attachments.stream().map(a -> Map.of("filename", a.filename(),
                                "content", java.util.Base64.getEncoder().encodeToString(a.content()))).toList());
                    }
                    byte[] body = JSON.writeValueAsBytes(m);
                    http.post().uri("/emails").contentType(MediaType.APPLICATION_JSON).contentLength(body.length).body(body)
                            .retrieve().toBodilessEntity();
                    log.info("Email sent: {}", subject);
                    return;
                } catch (Exception e) {
                    log.warn("Email attempt {} failed ({}): {}", attempt, subject, e.getMessage());
                    try { Thread.sleep(2000L * attempt); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); return; }
                }
            }
        });
    }
}
