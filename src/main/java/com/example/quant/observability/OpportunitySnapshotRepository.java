package com.example.quant.observability;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OpportunitySnapshotRepository extends JpaRepository<OpportunitySnapshotEntity, Long> {
    Optional<OpportunitySnapshotEntity> findFirstByScanIdOrderByCreatedAtDesc(String scanId);
}
