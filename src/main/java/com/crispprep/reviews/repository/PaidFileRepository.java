package com.crispprep.reviews.repository;

import com.crispprep.reviews.entity.PaidFile;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface PaidFileRepository extends JpaRepository<PaidFile, String> {
    interface Info { String getKey(); String getFileName(); Long getSize(); java.time.Instant getUpdatedAt(); }
    @Query("SELECT f.key AS key, f.fileName AS fileName, f.size AS size, f.updatedAt AS updatedAt FROM PaidFile f")
    List<Info> listInfo();   // without loading the PDF bytes
}
