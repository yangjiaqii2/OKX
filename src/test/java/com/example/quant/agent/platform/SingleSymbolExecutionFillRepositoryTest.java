package com.example.quant.agent.platform;

import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.*;

@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:execution_fills;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class SingleSymbolExecutionFillRepositoryTest {
    @Autowired SingleSymbolTradeRecordRepository trades;
    @Autowired SingleSymbolExecutionFillRepository fills;
    @Autowired EntityManager em;

    @Test void migrationClaimsOnlyVersionedRowsAndCompletedFactsSurviveUnrelatedSaves() {
        Instant now = Instant.parse("2026-10-01T01:00:00.123Z");
        var trade = new SingleSymbolTradeRecordEntity();
        trade.setAgentId(15L);
        trade.setUserName("alice");
        trade.setSymbol("BTC-USDT-SWAP");
        trade.setDirection("LONG");
        trade.setStatus("OPEN");
        trade.setOpenedAt(now);
        trade.setContractSize(BigDecimal.ONE);
        trade.setEntryPrice(BigDecimal.TEN);
        trade.setMarginUsdt(BigDecimal.ONE);
        trades.saveAndFlush(trade);
        assertThat(fills.due(now)).isEmpty();
        em.detach(trade);
        trade.setId(null);
        trade.setExitPolicyJson("{}");
        trade.setExchangeMode("DEMO");
        trades.saveAndFlush(trade);
        long id = trade.getId();
        var due = fills.due(now);
        assertThat(due).hasSize(1);
        assertThat(due.get(0).getId()).isEqualTo(id);
        assertThat(due.get(0).getCursorIndex()).isZero();
        var lease = now.plusSeconds(300);
        assertThat(fills.claim(id, now, lease)).isEqualTo(1);
        assertThat(fills.claim(id, now, lease)).isZero();
        assertThat(fills.finish(id, now, now, true)).isZero();
        assertThat(fills.finish(id, lease, now, true)).isOne();
        trade.setStatus("CLOSED");
        trades.saveAndFlush(trade);
        em.clear();
        var restored = trades.findById(id).orElseThrow();
        assertThat(restored.isExecutionFillAuditComplete()).isTrue();
        assertThat(restored.getExchangeMode()).isEqualTo("DEMO");
        assertThat(fills.due(now.plusSeconds(600))).isEmpty();
        fills.saveAndFlush(new SingleSymbolExecutionFill(id, "ENTRY", "ord1", "t1", "buy", BigDecimal.TEN,
                BigDecimal.ONE, new BigDecimal("-0.00000001"), "USDT", now, BigDecimal.TEN, null));
        em.clear();
        var saved = fills.findByTradeRecordIdInOrderByExecutedAtAscIdAsc(List.of(id)).get(0);
        assertThat(saved.getSignedFee()).isEqualByComparingTo("-0.00000001");
        assertThat(saved.getExecutedAt()).isEqualTo(now);
    }
}
