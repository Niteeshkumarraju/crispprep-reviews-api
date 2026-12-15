package com.crispprep.reviews.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

class RazorpayTest {

    private final Razorpay rzp = new Razorpay("rzp_test_abc", "test_secret", "hook_secret", "http://localhost:1");

    @Test
    void acceptsTheRealPaymentSignature() {
        String sig = Razorpay.hmacHex("test_secret", "order_1|pay_1");
        assertTrue(rzp.validPayment("order_1", "pay_1", sig));
        assertTrue(rzp.validPayment("order_1", "pay_1", sig.toUpperCase()));
    }

    @Test
    void rejectsTamperedOrMissingSignatures() {
        String sig = Razorpay.hmacHex("test_secret", "order_1|pay_1");
        assertFalse(rzp.validPayment("order_2", "pay_1", sig));        // signature for another order
        assertFalse(rzp.validPayment("order_1", "pay_1", Razorpay.hmacHex("wrong", "order_1|pay_1")));
        assertFalse(rzp.validPayment("order_1", "pay_1", null));
        assertFalse(rzp.validPayment(null, "pay_1", sig));
    }

    @Test
    void checksWebhookSignatures() {
        byte[] body = "{\"event\":\"payment.captured\"}".getBytes(StandardCharsets.UTF_8);
        assertTrue(rzp.validWebhook(body, Razorpay.hmacHex("hook_secret", new String(body, StandardCharsets.UTF_8))));
        assertFalse(rzp.validWebhook(body, Razorpay.hmacHex("test_secret", new String(body, StandardCharsets.UTF_8))));
        assertFalse(new Razorpay("k", "s", "", "http://x").validWebhook(body, "anything"));   // no webhook secret: refuse all
    }

    @Test
    void findsTheCapturedPaymentOfAnOrder() throws Exception {
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/orders/", (ex) -> {
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            String body = !("Basic " + java.util.Base64.getEncoder().encodeToString("rzp_test_abc:test_secret".getBytes())).equals(auth) ? "{}"
                    : ex.getRequestURI().getPath().contains("order_paid")
                    ? "{\"items\":[{\"id\":\"pay_f\",\"status\":\"failed\"},{\"id\":\"pay_ok\",\"status\":\"captured\",\"amount\":9900}]}"
                    : "{\"items\":[{\"id\":\"pay_f\",\"status\":\"failed\"}]}";
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close();
        });
        server.start();
        try {
            Razorpay r = new Razorpay("rzp_test_abc", "test_secret", "", "http://127.0.0.1:" + server.getAddress().getPort());
            assertEquals(java.util.Optional.of("pay_ok"), r.capturedPayment("order_paid"));
            assertEquals(java.util.Optional.empty(), r.capturedPayment("order_failed"));   // only failed attempts: not paid
        } finally { server.stop(0); }
    }

    @Test
    void knowsTestAndLiveMode() {
        assertTrue(rzp.enabled());
        assertTrue(rzp.testMode());
        assertFalse(new Razorpay("rzp_live_x", "s", "", "http://x").testMode());
        assertFalse(new Razorpay("", "", "", "http://x").enabled());
    }
}
