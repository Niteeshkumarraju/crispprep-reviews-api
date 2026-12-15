package com.crispprep.reviews.entity;

import jakarta.persistence.*;

import java.time.Instant;

/** One sitting of a mock test. The first submitted attempt of a user is the ranked one; later ones are practice. */
@Entity
@Table(name = "mock_attempt", indexes = {
        @Index(name = "ix_mock_attempt_user", columnList = "user_id, mock_id"),
        @Index(name = "ix_mock_attempt_rank", columnList = "mock_id, ranked, score_milli")})
public class MockAttempt {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "user_id", nullable = false) private Long userId;
    @Column(name = "mock_id", nullable = false, length = 40) private String mockId;
    @Column(name = "started_at", nullable = false) private Instant startedAt = Instant.now();
    @Column(name = "ends_at", nullable = false) private Instant endsAt;
    @Column(name = "submitted_at") private Instant submittedAt;
    @Column(nullable = false, length = 1000) private String answers = "";   // "2,-1,0,..." (-1 = not answered)
    @Column(nullable = false, length = 400) private String marked = "";     // "0100..." marked for review
    @Column(name = "right_count") private Integer right;
    @Column(name = "wrong_count") private Integer wrong;
    @Column(name = "skipped_count") private Integer skipped;
    @Column(name = "score_milli") private Integer scoreMilli;                 // score x 1000, so ranking never compares doubles
    private Integer seconds;
    @Column(nullable = false) private boolean ranked;

    protected MockAttempt() { }
    public MockAttempt(Long userId, String mockId, int minutes) {
        this.userId = userId; this.mockId = mockId; this.endsAt = startedAt.plusSeconds(60L * minutes);
    }

    public boolean submitted() { return submittedAt != null; }
    public void save(String answers, String marked) { this.answers = answers; this.marked = marked; }
    public void finish(int right, int wrong, int skipped, int scoreMilli, int seconds, boolean ranked, Instant at) {
        this.right = right; this.wrong = wrong; this.skipped = skipped; this.scoreMilli = scoreMilli;
        this.seconds = seconds; this.ranked = ranked; this.submittedAt = at;
    }

    public Long getId() { return id; }
    public Long getUserId() { return userId; }
    public String getMockId() { return mockId; }
    public Instant getStartedAt() { return startedAt; }
    public Instant getEndsAt() { return endsAt; }
    public Instant getSubmittedAt() { return submittedAt; }
    public String getAnswers() { return answers; }
    public String getMarked() { return marked; }
    public Integer getRight() { return right; }
    public Integer getWrong() { return wrong; }
    public Integer getSkipped() { return skipped; }
    public Integer getScoreMilli() { return scoreMilli; }
    public Integer getSeconds() { return seconds; }
    public boolean isRanked() { return ranked; }
}
