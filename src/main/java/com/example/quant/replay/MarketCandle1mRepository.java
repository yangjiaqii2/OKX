package com.example.quant.replay;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MarketCandle1mRepository extends JpaRepository<MarketCandle1mEntity, Long> {
    Optional<MarketCandle1mEntity> findBySymbolAndOpenTime(String symbol, Instant openTime);

    List<MarketCandle1mEntity> findBySymbolAndOpenTimeBetweenOrderByOpenTimeAsc(
            String symbol, Instant fromInclusive, Instant toInclusive);

    List<MarketCandle1mEntity> findByOpenTimeBetweenOrderByOpenTimeAscSymbolAsc(
            Instant fromInclusive, Instant toInclusive);

    long deleteByOpenTimeBefore(Instant cutoff);
}
