package com.crispprep.reviews.service;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class MailServiceTest {

    @Test
    void sendsAttachmentsBase64Encoded() throws Exception {
        CompletableFuture<String> got = new CompletableFuture<>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/emails", (ex) -> {
            got.complete(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] b = "{\"id\":\"e1\"}".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length); ex.getResponseBody().write(b); ex.close();
        });
        server.start();
        try {
            MailService m = new MailService("re_test", "CrispPrep <orders@crispprep.in>", "support@crispprep.in", "http://127.0.0.1:" + server.getAddress().getPort());
            m.send("buyer@test.local", "Order", "<p>hi</p>", "hi", List.of(new MailService.Attachment("CrispPrep - Book.pdf", "%PDF-1.7 test".getBytes(StandardCharsets.UTF_8))));
            String body = got.get(10, TimeUnit.SECONDS);
            assertTrue(body.contains("\"attachments\""));
            assertTrue(body.contains("\"filename\":\"CrispPrep - Book.pdf\""));
            assertTrue(body.contains(java.util.Base64.getEncoder().encodeToString("%PDF-1.7 test".getBytes(StandardCharsets.UTF_8))));
        } finally { server.stop(0); }
    }

    @Test
    void plainEmailsHaveNoAttachmentsField() throws Exception {
        CompletableFuture<String> got = new CompletableFuture<>();
        var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/emails", (ex) -> {
            got.complete(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            ex.sendResponseHeaders(200, -1); ex.close();
        });
        server.start();
        try {
            new MailService("re_test", "a <a@b.c>", "s@b.c", "http://127.0.0.1:" + server.getAddress().getPort()).send("x@test.local", "S", "<p>h</p>", "h");
            assertFalse(got.get(10, TimeUnit.SECONDS).contains("attachments"));
        } finally { server.stop(0); }
    }
}
