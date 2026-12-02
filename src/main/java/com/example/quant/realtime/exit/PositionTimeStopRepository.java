package com.example.quant.realtime.exit;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PositionTimeStopRepository extends JpaRepository<PositionTimeStopEntity, Long> {
    Optional<PositionTimeStopEntity> findByOrderId(String orderId);

    List<PositionTimeStopEntity> findByStatusOrderByExpireAtAsc(String status);
}
