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
    @Column(name = "counted_at") private Instant countedAt;   // when a download last used up one of the allowed downloads

    /** Downloading again within this window is free: a failed save or a second phone doesn't use up the limit. */
    public static final java.time.Duration GRACE = java.time.Duration.ofHours(24);

    protected PaidDownload() { }
    public PaidDownload(Long userId, String fileKey) { this.userId = userId; this.fileKey = fileKey; }
    private boolean inGrace(Instant now) { return countedAt != null && countedAt.plus(GRACE).isAfter(now); }
    /** May download now: under the limit, or within 24 hours of the last counted download. */
    public boolean allowed(int limit) { return count < limit || inGrace(Instant.now()); }
    /** Records a download; it only uses up one of the allowed downloads if the last counted one is over 24 hours old. */
    public boolean add() {
        Instant now = Instant.now(); lastAt = now;
        if (inGrace(now)) return false;
        count++; countedAt = now; return true;
    }
    /** Admin: give the buyer all their downloads back (e.g. their browser could not save the file). */
    public void reset() { count = 0; countedAt = null; }
    public Long getUserId() { return userId; }
    public String getFileKey() { return fileKey; }
    public int getCount() { return count; }
    public Instant getLastAt() { return lastAt; }
}
