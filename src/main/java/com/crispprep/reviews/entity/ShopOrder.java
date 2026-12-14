package com.crispprep.reviews.entity;

import jakarta.persistence.*;

import java.time.Instant;

/** One Razorpay order for a paid e-book. Only PAID orders give access to the files. */
@Entity
@Table(name = "shop_order", indexes = {
        @Index(name = "ix_order_user", columnList = "user_id"),
        @Index(name = "ix_order_status", columnList = "status")},
       uniqueConstraints = {
        @UniqueConstraint(name = "uk_order_rzp", columnNames = "rzp_order_id"),
        @UniqueConstraint(name = "uk_order_receipt", columnNames = "receipt")})
public class ShopOrder {

    public enum Status { CREATED, PAID, FAILED, REFUNDED }

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(nullable = false, length = 24) private String receipt;               // shown to the buyer, e.g. CP-261212-7K2QF
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(nullable = false, length = 190) private String email;                // the email stamped on the PDFs
    @Column(name = "product_id", nullable = false, length = 40) private String productId;
    @Column(name = "product_title", nullable = false, length = 160) private String productTitle;
    @Column(name = "amount_paise", nullable = false) private Integer amountPaise;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 12) private Status status = Status.CREATED;
    @Column(name = "rzp_order_id", length = 40) private String rzpOrderId;
    @Column(name = "rzp_payment_id", length = 40) private String rzpPaymentId;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "paid_at") private Instant paidAt;
    @Column(name = "refunded_at") private Instant refundedAt;
    @Column(name = "test_mode") private Boolean testMode;
    @Column(name = "paid_mail_at") private Instant paidMailAt;        // confirmation email sent (claimed once, so never twice)
    @Column(name = "refund_mail_at") private Instant refundMailAt;              // paid with rzp_test_ keys (no real money); null = before this was recorded

    protected ShopOrder() { }
    public ShopOrder(String receipt, Long userId, String email, String productId, String productTitle, int amountPaise) {
        this.receipt = receipt; this.userId = userId; this.email = email;
        this.productId = productId; this.productTitle = productTitle; this.amountPaise = amountPaise;
    }

    public void attachRazorpayOrder(String rzpOrderId, boolean testMode) { this.rzpOrderId = rzpOrderId; this.testMode = testMode; }
    /** Real-money orders are never deleted; test orders (and old ones from before the flag) can be. */
    public boolean removable() { return !Boolean.FALSE.equals(testMode); }

    /** Returns true when this call changed the order to PAID (so each order is counted once). */
    public boolean markPaid(String paymentId) {
        if (status == Status.PAID || status == Status.REFUNDED) return false;
        status = Status.PAID; rzpPaymentId = paymentId; paidAt = Instant.now();
        return true;
    }
    public void markFailed() { if (status == Status.CREATED) status = Status.FAILED; }
    public void markRefunded() { if (status == Status.PAID) { status = Status.REFUNDED; refundedAt = Instant.now(); } }

    public Long getId() { return id; }
    public String getReceipt() { return receipt; }
    public Long getUserId() { return userId; }
    public String getEmail() { return email; }
    public String getProductId() { return productId; }
    public String getProductTitle() { return productTitle; }
    public Integer getAmountPaise() { return amountPaise; }
    public Status getStatus() { return status; }
    public String getRzpOrderId() { return rzpOrderId; }
    public String getRzpPaymentId() { return rzpPaymentId; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getPaidAt() { return paidAt; }
    public Instant getRefundedAt() { return refundedAt; }
    public Boolean getTestMode() { return testMode; }
}
