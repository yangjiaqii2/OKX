package com.example.quant.ledger;

import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TradeFillRepository extends JpaRepository<TradeFillEntity, Long> {
    Optional<TradeFillEntity> findByUserNameAndInstIdAndTradeId(String userName, String instId, String tradeId);
    List<TradeFillEntity> findByUserName(String userName);

    @org.springframework.data.jpa.repository.Query("""
            select f from TradeFillEntity f where f.userName = :owner and exists (
                select r.id from ClosePositionRecordEntity r
                 where r.userName = :owner and r.status = 'CLOSED' and r.singleSymbolAgentId is null
                   and r.pendingOrderId is not null and r.instId = f.instId
                   and (r.pendingOrderId = f.pendingOrderId
                        or (f.pendingOrderId is null and r.closeOrderId = f.ordId)))
            """)
    List<TradeFillEntity> findSettledLifecycleFills(String owner);

    List<TradeFillEntity> findByUserNameAndPendingOrderId(String userName, String pendingOrderId);
    List<TradeFillEntity> findByPendingOrderId(String pendingOrderId);
}
