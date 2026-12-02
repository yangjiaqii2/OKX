package com.example.quant.agent.platform;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

interface SingleSymbolProtectionLegRepository extends JpaRepository<SingleSymbolProtectionLeg, String> {
    @org.springframework.data.jpa.repository.Query("""
            select case when count(leg) > 0 then true else false end from SingleSymbolProtectionLeg leg
            where leg.terminal = false and leg.tradeId in
            (select trade.id from SingleSymbolTradeRecordEntity trade where trade.agentId = :agentId)
            """)
    boolean existsOutstandingByAgentId(@org.springframework.data.repository.query.Param("agentId") Long agentId);

    @org.springframework.data.jpa.repository.Query("""
            select leg from SingleSymbolProtectionLeg leg, SingleSymbolTradeRecordEntity trade
            where trade.id = leg.tradeId and trade.userName = :owner and trade.exitPolicyJson is not null
              and leg.clientId in :ids
            """)
    List<SingleSymbolProtectionLeg> currentOwned(String owner, java.util.Collection<String> ids);

    List<SingleSymbolProtectionLeg> findByTradeIdInOrderByTradeIdAscGenerationAscClientIdAsc(List<Long> ids);

    List<SingleSymbolProtectionLeg> findByTradeIdOrderByGenerationAsc(Long tradeId);
}
