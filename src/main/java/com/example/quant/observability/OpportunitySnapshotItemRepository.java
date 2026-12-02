package com.example.quant.observability;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OpportunitySnapshotItemRepository extends JpaRepository<OpportunitySnapshotItemEntity, Long> {
    List<OpportunitySnapshotItemEntity> findBySnapshotIdOrderByRankNoAsc(Long snapshotId);
}
