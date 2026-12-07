package com.example.quant.agent.platform;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

public interface DirectionSignalAuditRepository extends JpaRepository<DirectionSignalAuditEntity, Long> {
    // An audit insert failure must not mark the caller's trading transaction rollback-only.
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    <S extends DirectionSignalAuditEntity> S saveAndFlush(S entity);

    @Query(value = """
            select * from direction_signal_audit where sym_outcome = 'PENDING' and id < :beforeId
            and eval_window_minutes > 0 and timestampadd(minute, eval_window_minutes, evaluated_at) <= :cutoff
            and entry_ref_price > 0 and (final_direction in ('LONG','SHORT')
                 or (final_direction = 'SKIP' and candidate_direction in ('LONG','SHORT')))
            order by id desc
            """, nativeQuery = true)
    List<DirectionSignalAuditEntity> pendingBefore(long beforeId, Instant cutoff, Pageable page);

    @Modifying
    @Transactional
    @Query("""
            update DirectionSignalAuditEntity a set a.symOutcome = :outcome, a.mfePct = :mfe,
            a.maePct = :mae, a.settledAt = :now where a.id = :id and a.symOutcome = 'PENDING'
            """)
    int settle(long id, String outcome, BigDecimal mfe, BigDecimal mae, Instant now);

    interface GroupCount {
        String getFinalDirection();
        String getSetupType();
        BigDecimal getTotalScore();
        String getNewsState();
        String getOutcome();
        long getSamples();
    }

    @Query("""
            select a.finalDirection as finalDirection, a.setupType as setupType,
            a.totalScore as totalScore, a.newsState as newsState, a.symOutcome as outcome,
            count(a) as samples from DirectionSignalAuditEntity a
            where a.agentId in (select t.id from TradingAgentEntity t where t.userName = :userName)
            and a.evaluatedAt >= :since and a.evaluatedAt <= :until and (:symbol is null or a.symbol = :symbol)
            group by a.finalDirection, a.setupType, a.totalScore, a.newsState, a.symOutcome
            """)
    List<GroupCount> counts(String userName, Instant since, Instant until, String symbol);
}
