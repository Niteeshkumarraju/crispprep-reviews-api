package com.crispprep.reviews.repository;

import com.crispprep.reviews.entity.MockAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface MockAttemptRepository extends JpaRepository<MockAttempt, Long> {
    Optional<MockAttempt> findFirstByUserIdAndMockIdAndSubmittedAtIsNullOrderByStartedAtDesc(Long userId, String mockId);
    Optional<MockAttempt> findFirstByUserIdAndMockIdAndSubmittedAtIsNotNullOrderBySubmittedAtDesc(Long userId, String mockId);
    Optional<MockAttempt> findFirstByUserIdAndMockIdAndRankedTrue(Long userId, String mockId);
    long countByUserIdAndMockIdAndSubmittedAtIsNotNull(Long userId, String mockId);
    long countByMockIdAndRankedTrue(String mockId);
    long countByMockId(String mockId);

    /** How many ranked attempts beat this score (higher score, or the same score in less time). */
    @Query("SELECT COUNT(a) FROM MockAttempt a WHERE a.mockId = :mock AND a.ranked = true AND "
         + "(a.scoreMilli > :score OR (a.scoreMilli = :score AND a.seconds < :seconds))")
    long countAhead(@Param("mock") String mock, @Param("score") int score, @Param("seconds") int seconds);

    @Query("SELECT MAX(a.scoreMilli) FROM MockAttempt a WHERE a.mockId = :mock AND a.ranked = true")
    Integer topScore(@Param("mock") String mock);

    @Query("SELECT AVG(a.scoreMilli) FROM MockAttempt a WHERE a.mockId = :mock AND a.ranked = true")
    Double averageScore(@Param("mock") String mock);

    List<MockAttempt> findByMockIdAndSubmittedAtIsNullAndEndsAtBefore(String mockId, java.time.Instant before);
}
