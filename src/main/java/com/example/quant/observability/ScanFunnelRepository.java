package com.example.quant.observability;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ScanFunnelRepository extends JpaRepository<ScanFunnelEntity, Long> {
    Optional<ScanFunnelEntity> findByScanId(String scanId);
}
