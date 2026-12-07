package com.example.quant.agent.platform;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TradingAgentRepository extends JpaRepository<TradingAgentEntity, Long> {
    // Serialize memory mutations even when the agent has no memory rows yet.
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query("select a from TradingAgentEntity a where a.id = :id and a.userName = :owner")
    Optional<TradingAgentEntity> lockMemoryOwner(Long id, String owner);

    /** merge() returns the managed copy. The detached caller needs its post-flush revision. */
    default long flushRevision(TradingAgentEntity agent) {
        return saveAndFlush(agent).getRevision();
    }

    @org.springframework.data.jpa.repository.Query("select a from TradingAgentEntity a where a.userName = :userName and a.archivedAt is null order by a.updatedAt desc")
    List<TradingAgentEntity> findByUserNameOrderByUpdatedAtDesc(String userName);

    @org.springframework.data.jpa.repository.Query("select a from TradingAgentEntity a where a.id = :id and a.userName = :userName and a.archivedAt is null")
    Optional<TradingAgentEntity> findByIdAndUserName(Long id, String userName);

    List<TradingAgentEntity> findByStatusOrderByUpdatedAtAsc(TradingAgentStatus status);

    List<TradingAgentEntity> findByModeAndActiveSymbolIsNotNull(TradingAgentMode mode);

    Optional<TradingAgentEntity> findByUserNameAndActiveSymbol(String userName, String activeSymbol);

    long countByUserNameAndModeAndActiveSymbolIsNotNull(String userName, TradingAgentMode mode);

    List<TradingAgentEntity> findByArchivedAtIsNotNullAndActivePositionSideIsNotNull();

    List<TradingAgentEntity> findByArchivedAtIsNull();

    @org.springframework.data.jpa.repository.Query("select count(a) from TradingAgentEntity a where a.userName = :userName and a.archivedAt is null")
    long countByUserName(String userName);
}
