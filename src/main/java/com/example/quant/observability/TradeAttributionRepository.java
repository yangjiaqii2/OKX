package com.example.quant.observability;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TradeAttributionRepository extends JpaRepository<TradeAttributionEntity, Long> {
    Optional<TradeAttributionEntity> findByOrderId(String orderId);
}
