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
    void knowsTestAndLiveMode() {
        assertTrue(rzp.enabled());
        assertTrue(rzp.testMode());
        assertFalse(new Razorpay("rzp_live_x", "s", "", "http://x").testMode());
        assertFalse(new Razorpay("", "", "", "http://x").enabled());
    }
}
