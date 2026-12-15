package com.crispprep.reviews.repository;

import com.crispprep.reviews.entity.MockTest;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface MockTestRepository extends JpaRepository<MockTest, String> {
    /** Everything but the question JSON, for lists. */
    interface Info { String getId(); String getTitle(); String getProductId(); Integer getMinutes(); Double getNegative(); Integer getQuestionCount(); java.time.Instant getUpdatedAt(); }
    @Query("SELECT m.id AS id, m.title AS title, m.productId AS productId, m.minutes AS minutes, m.negative AS negative, m.questionCount AS questionCount, m.updatedAt AS updatedAt FROM MockTest m ORDER BY m.updatedAt DESC")
    List<Info> listInfo();
}
