package com.crispprep.reviews.service;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Map;

/**
 * Talks to Razorpay: creates orders and checks signatures. The key secret stays on the server (Render env var);
 * the browser only ever sees the key id.
 */
@Service
public class Razorpay {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RzpOrder(String id, Integer amount, String currency, String status) { }

    private static final tools.jackson.databind.ObjectMapper JSON = tools.jackson.databind.json.JsonMapper.builder().build();
    private final String keyId, keySecret, webhookSecret;
    private final RestClient http;

    public Razorpay(@Value("${app.razorpay.key-id:}") String keyId,
                    @Value("${app.razorpay.key-secret:}") String keySecret,
                    @Value("${app.razorpay.webhook-secret:}") String webhookSecret,
                    @Value("${app.razorpay.api-base:https://api.razorpay.com}") String apiBase) {
        this.keyId = keyId == null ? "" : keyId.trim();
        this.keySecret = keySecret == null ? "" : keySecret.trim();
        this.webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
        String basic = Base64.getEncoder().encodeToString((this.keyId + ":" + this.keySecret).getBytes(StandardCharsets.UTF_8));
        this.http = RestClient.builder().baseUrl(apiBase).defaultHeader("Authorization", "Basic " + basic).build();
    }

    public boolean enabled() { return !keyId.isEmpty() && !keySecret.isEmpty(); }
    public boolean webhookEnabled() { return !webhookSecret.isEmpty(); }
    public String keyId() { return keyId; }
    public boolean testMode() { return keyId.startsWith("rzp_test_"); }

    public RzpOrder createOrder(int amountPaise, String receipt, Map<String, String> notes) {
        byte[] body = JSON.writeValueAsBytes(Map.of("amount", amountPaise, "currency", "INR", "receipt", receipt, "notes", notes));
        return http.post().uri("/v1/orders").contentType(MediaType.APPLICATION_JSON).contentLength(body.length)
                .body(body)   // plain bytes with a Content-Length, not a chunked stream
                .retrieve().body(RzpOrder.class);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RzpPayment(String id, String status, Integer amount) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RzpPayments(java.util.List<RzpPayment> items) { }

    /** Asks Razorpay for this order's payments; returns the id of a captured one, if any (the admin "check" button). */
    public java.util.Optional<String> capturedPayment(String orderId) {
        RzpPayments p = http.get().uri("/v1/orders/{id}/payments", orderId).retrieve().body(RzpPayments.class);
        if (p == null || p.items() == null) return java.util.Optional.empty();
        return p.items().stream().filter(x -> "captured".equals(x.status())).map(RzpPayment::id).findFirst();
    }

    /** Checkout's handler sends order id, payment id and this signature; only Razorpay (and we) know the secret. */
    public boolean validPayment(String orderId, String paymentId, String signature) {
        if (orderId == null || paymentId == null || signature == null) return false;
        return same(hmacHex(keySecret, orderId + "|" + paymentId), signature);
    }

    public boolean validWebhook(byte[] body, String signature) {
        if (!webhookEnabled() || body == null || signature == null) return false;
        return same(hmacHex(webhookSecret, new String(body, StandardCharsets.UTF_8)), signature);
    }

    static String hmacHex(String secret, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean same(String a, String b) {   // constant time, so the signature can't be guessed byte by byte
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.trim().toLowerCase().getBytes(StandardCharsets.UTF_8));
    }
}
