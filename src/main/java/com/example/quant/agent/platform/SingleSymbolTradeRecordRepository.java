package com.example.quant.agent.platform;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface SingleSymbolTradeRecordRepository extends JpaRepository<SingleSymbolTradeRecordEntity, Long> {
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT COUNT(*) FROM single_symbol_protection_leg l
            JOIN single_symbol_trade_record r ON r.id = l.trade_id
            WHERE l.client_id = :clientId AND r.user_name = :owner AND r.symbol = :symbol
              AND (LOWER(r.direction) = LOWER(:side) OR :side = 'net')
              AND ((r.direction = 'LONG' AND :orderSide = 'sell') OR (r.direction = 'SHORT' AND :orderSide = 'buy'))
            """, nativeQuery = true)
    long countOwnedProtection(String clientId, String owner, String symbol, String side, String orderSide);

    interface SettledTrade {
        String getOrderId();
        String getSymbol();
        java.time.Instant getClosedAt();
        java.math.BigDecimal getRealizedPnlUsdt();
    }

    @org.springframework.data.jpa.repository.Query("""
            select r.orderId as orderId, r.symbol as symbol, r.closedAt as closedAt,
                   r.realizedPnlUsdt as realizedPnlUsdt from SingleSymbolTradeRecordEntity r
             where r.userName = :owner and r.status = 'CLOSED' and r.orderId is not null
               and r.orderId not like 'PAPER-%' and r.closedAt is not null and r.realizedPnlUsdt is not null
             order by r.closedAt, r.id
            """)
    List<SettledTrade> findSettledExchangeTrades(String owner);

    List<SingleSymbolTradeRecordEntity> findByAgentIdAndUserNameOrderByOpenedAtDesc(
            Long agentId, String userName, Pageable pageable);

    List<SingleSymbolTradeRecordEntity> findByUserNameOrderByOpenedAtDesc(String userName, Pageable pageable);

    long countByAgentIdAndStatus(Long agentId, String status);

    Optional<SingleSymbolTradeRecordEntity> findFirstByAgentIdAndStatusOrderByOpenedAtDesc(Long agentId, String status);

    Optional<SingleSymbolTradeRecordEntity> findFirstByAgentIdOrderByOpenedAtDesc(Long agentId);

    List<SingleSymbolTradeRecordEntity> findByAgentIdOrderByOpenedAtAsc(Long agentId);
}
