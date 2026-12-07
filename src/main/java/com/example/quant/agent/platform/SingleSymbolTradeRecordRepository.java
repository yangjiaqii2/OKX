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

    @org.springframework.data.jpa.repository.Query(value = """
            SELECT COUNT(*) FROM single_symbol_trade_record r
            WHERE r.user_name = :owner AND r.symbol = :symbol AND r.direction = :direction
              AND r.status = 'CLOSED' AND r.closed_at IS NOT NULL AND r.order_id NOT LIKE 'PAPER-%'
              AND (r.exchange_mode = :exchangeMode OR (r.exchange_mode IS NULL AND r.exit_policy_json IS NULL))
              AND ((:reduceOnly = FALSE AND r.order_id = :exchangeId)
                OR (:reduceOnly = TRUE AND ((r.attachment_terminal = TRUE AND r.attached_algo_id = :exchangeId)
                  OR EXISTS (SELECT 1 FROM single_symbol_protection_leg l WHERE l.trade_id = r.id
                              AND l.terminal = TRUE AND l.exchange_order_id = :exchangeId))))
            """, nativeQuery = true)
    long countClosedTradesOwningOrder(String owner, String symbol, String direction, String exchangeMode,
                                      boolean reduceOnly, String exchangeId);

    @org.springframework.data.jpa.repository.Query("""
            select t from SingleSymbolTradeRecordEntity t
            where t.agentId = :agentId and t.userName = :owner and t.symbol = :symbol and t.status = 'CLOSED'
              and (t.closedAt < :closedAt or (t.closedAt = :closedAt and t.id <= :tradeId))
            order by t.closedAt desc, t.id desc
            """)
    List<SingleSymbolTradeRecordEntity> recentClosedForReflection(Long agentId, String owner, String symbol,
            java.time.Instant closedAt, Long tradeId, Pageable pageable);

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

    List<SingleSymbolTradeRecordEntity> findTop6ByAgentIdAndStatusOrderByClosedAtDesc(Long agentId, String status);

    List<SingleSymbolTradeRecordEntity> findTop2ByAgentIdAndStatusAndDirectionAndClosedAtBetweenOrderByClosedAtDescIdDesc(
            Long agentId, String status, String direction, java.time.Instant from, java.time.Instant to);
}
