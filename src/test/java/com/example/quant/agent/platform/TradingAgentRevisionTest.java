package com.example.quant.agent.platform;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class TradingAgentRevisionTest {
    @Autowired TradingAgentRepository agents;
    @Autowired PlatformTransactionManager transactions;

    @Test void oldPauseSnapshotCannotEraseCommittedExchangeIntent() {
        TradingAgentEntity created = new TradingAgentEntity();
        created.setUserName("revision-test");
        created.setName("revision-test");
        created.setCreatedAt(Instant.now());
        created.setUpdatedAt(created.getCreatedAt());
        created.setStatus(TradingAgentStatus.RUNNING);
        Long id = agents.saveAndFlush(created).getId();
        try {
            TradingAgentEntity userSnapshot = agents.findById(id).orElseThrow();
            TradingAgentEntity execution = agents.findById(id).orElseThrow();
            execution.setPendingEntryJson("{\"id\":\"original-entry\"}");
            execution.setRevision(agents.flushRevision(execution));
            userSnapshot.setStatus(TradingAgentStatus.PAUSED);
            assertThatThrownBy(() -> agents.saveAndFlush(userSnapshot))
                    .isInstanceOf(OptimisticLockingFailureException.class);

            TradingAgentEntity committed = agents.findById(id).orElseThrow();
            assertThat(committed.getPendingEntryJson()).isEqualTo(execution.getPendingEntryJson());
            assertThat(committed.getStatus()).isEqualTo(TradingAgentStatus.RUNNING);
            assertThat(committed.getVersionNo()).isEqualTo(created.getVersionNo());

            // A failed ledger write must roll back both the cleared intent and its revision.
            long intentRevision = execution.getRevision();
            execution.setPendingEntryJson(null);
            execution.setActiveOrderId("confirmed-order");
            var tx = new TransactionTemplate(transactions);
            assertThatThrownBy(() -> tx.executeWithoutResult(status -> {
                assertThat(agents.flushRevision(execution)).isGreaterThan(intentRevision);
                throw new IllegalStateException("ledger rollback");
            })).hasMessage("ledger rollback");
            assertThat(agents.findById(id).orElseThrow().getPendingEntryJson()).isEqualTo(committed.getPendingEntryJson());
            assertThat(execution.getRevision()).isEqualTo(intentRevision);

            execution.setRevision(agents.flushRevision(execution));
            execution.setLastDecision("SETTLED");
            execution.setRevision(agents.flushRevision(execution));
            TradingAgentEntity latest = agents.findById(id).orElseThrow();
            assertThat(latest.getRevision()).isEqualTo(execution.getRevision());
            assertThat(latest.getActiveOrderId()).isEqualTo("confirmed-order");
            assertThat(latest.getPendingEntryJson()).isNull();
        } finally {
            agents.deleteById(id);
        }
    }
}
