package com.crispprep.reviews.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * An online mock test (questions + answers as JSON), uploaded from the admin panel. Stored only in the database:
 * the code repository is public, so paid questions never live there. Buyers of {@code productId} can take it.
 */
@Entity
@Table(name = "mock_test")
public class MockTest {

    @Id @Column(length = 40) private String id;                       // e.g. "ca2026-grand"
    @Column(nullable = false, length = 160) private String title;
    @Column(name = "product_id", nullable = false, length = 60) private String productId;   // the e-book that unlocks it
    @Column(nullable = false) private Integer minutes;
    @Column(nullable = false) private Double negative;                // marks lost per wrong answer, e.g. 1/3
    @Column(name = "question_count", nullable = false) private Integer questionCount;

    @JdbcTypeCode(SqlTypes.VARBINARY)
    @Column(name = "json_data", nullable = false, length = 2_000_000)
    @Basic(fetch = FetchType.LAZY)
    private byte[] json;

    @Column(name = "updated_at", nullable = false) private Instant updatedAt = Instant.now();

    protected MockTest() { }
    public MockTest(String id) { this.id = id; }

    public void replace(String title, String productId, int minutes, double negative, int questionCount, byte[] json) {
        this.title = title; this.productId = productId; this.minutes = minutes; this.negative = negative;
        this.questionCount = questionCount; this.json = json; this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getProductId() { return productId; }
    public Integer getMinutes() { return minutes; }
    public Double getNegative() { return negative; }
    public Integer getQuestionCount() { return questionCount; }
    public byte[] getJson() { return json; }
    public Instant getUpdatedAt() { return updatedAt; }
}
