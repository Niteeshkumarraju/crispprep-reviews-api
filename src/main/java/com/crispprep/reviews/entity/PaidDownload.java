package com.crispprep.reviews.entity;

import jakarta.persistence.*;

import java.time.Instant;

/** How many times a buyer has downloaded one paid file (there is a limit per file). */
@Entity
@Table(name = "paid_download", uniqueConstraints = @UniqueConstraint(name = "uk_paid_dl", columnNames = {"user_id", "file_key"}))
public class PaidDownload {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "file_key", nullable = false, length = 40) private String fileKey;
    @Column(nullable = false) private Integer count = 0;
    @Column(name = "last_at") private Instant lastAt;

    protected PaidDownload() { }
    public PaidDownload(Long userId, String fileKey) { this.userId = userId; this.fileKey = fileKey; }
    public void add() { count++; lastAt = Instant.now(); }
    public Long getUserId() { return userId; }
    public String getFileKey() { return fileKey; }
    public int getCount() { return count; }
    public Instant getLastAt() { return lastAt; }
}
