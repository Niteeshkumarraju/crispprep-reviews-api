package com.crispprep.reviews.repository;

import com.crispprep.reviews.entity.PaidDownload;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PaidDownloadRepository extends JpaRepository<PaidDownload, Long> {
    Optional<PaidDownload> findByUserIdAndFileKey(Long userId, String fileKey);
    List<PaidDownload> findByUserId(Long userId);
}
