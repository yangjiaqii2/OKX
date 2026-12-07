package com.example.quant.agent.platform;

import com.example.quant.crypto.OkxMarketService;
import com.example.quant.crypto.dto.ContractCandle;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@DataJpaTest(properties = "spring.datasource.url=jdbc:h2:mem:direction_signal_audit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
class DirectionSignalAuditServiceTest {
    private static final Instant START = Instant.parse("2026-01-01T10:00:00Z");
    private static final BigDecimal ENTRY = new BigDecimal("100");
    private static final BigDecimal TARGET = new BigDecimal("0.0060");
    private static final String SYMBOL = "BTC-USDT-SWAP";

    @Test void firstTouchIsChronologicalAndExcursionsCoverTheWholeWindow() {
        var bars = quietWindow(START);
        bars.set(2, bar(START.plusSeconds(120), "100.60", "99.90"));
        bars.set(10, bar(START.plusSeconds(600), "101.5", "98.0"));
        Collections.reverse(bars);
        var longResult = measure("LONG", bars);
        assertThat(longResult.outcome()).isEqualTo("WIN");
        assertThat(longResult.mfe()).isEqualByComparingTo("0.015");
        assertThat(longResult.mae()).isEqualByComparingTo("0.020");
        var shortResult = measure("SHORT", bars);
        assertThat(shortResult.outcome()).isEqualTo("LOSS");
        assertThat(shortResult.mfe()).isEqualByComparingTo("0.020");
        assertThat(shortResult.mae()).isEqualByComparingTo("0.015");

        bars = quietWindow(START);
        bars.set(0, bar(START, "100.0", "99.40"));
        bars.set(1, bar(START.plusSeconds(60), "101.0", "99.90"));
        assertThat(measure("SHORT", bars).outcome()).isEqualTo("WIN");
        assertThat(measure("LONG", bars).outcome()).isEqualTo("LOSS");
    }

    @Test void timeoutRequiresCompleteDataAndIgnoresBarsCrossingEitherWindowEdge() {
        Instant evaluated = START.plusSeconds(12);
        Instant first = DirectionSignalAuditService.firstFullMinute(evaluated);
        assertThat(first).isEqualTo(START.plusSeconds(60));
        assertThat(DirectionSignalAuditService.firstFullMinute(START)).isEqualTo(START);
        Instant end = START.plusSeconds(1800);
        var bars = quietWindow(START);
        bars.set(0, bar(START, "101", "98"));
        bars.add(bar(end, "101", "98"));
        assertThat(DirectionSignalAuditService.measure("LONG", ENTRY, TARGET, first, end, bars)
                .orElseThrow().outcome()).isEqualTo("TIMEOUT");
        bars.remove(20);
        assertThat(DirectionSignalAuditService.measure("LONG", ENTRY, TARGET, first, end, bars)).isEmpty();
    }

    @Test void settledCountsAndSyntheticBlockedOutcomesStayInTheOwnersReport(
            @Autowired DirectionSignalAuditRepository audit, @Autowired TradingAgentRepository agents) {
        long alice = owner("alice", agents);
        long bob = owner("bob", agents);
        Instant at = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).minusSeconds(3600);
        var market = mock(OkxMarketService.class);
        var service = new DirectionSignalAuditService(audit, market, true);
        var bars = quietWindow(at);
        bars.set(3, bar(at.plusSeconds(180), "100.6", "99.8"));
        when(market.historicalCandlesBefore(SYMBOL, "1m", at.plusSeconds(1800), Duration.ofSeconds(3))).thenReturn(bars);
        service.record(signal(alice, SYMBOL, "LONG", "LONG", 84.5, at));
        service.record(signal(alice, SYMBOL, "SHORT", null, 90, at));
        service.record(signal(alice, SYMBOL, null, "SKIP", 45, at));
        service.record(signal(bob, SYMBOL, "LONG", "LONG", 83, at));
        // Different symbol with no history stays pending until a later pass.
        service.record(signal(alice, "ETH-USDT-SWAP", "SHORT", "SHORT", 89.5, at));
        service.settleExpired();
        var report = service.stats("alice", 2, "btc-usdt-swap");
        assertThat(report.total()).isEqualTo(new DirectionSignalAuditService.Counts(1, 1, 1, 0));
        assertThat(report.byDecision().get("ALLOWED").getWinRatePct()).isEqualByComparingTo("100");
        assertThat(report.byDecision().get("BLOCKED").getWinRatePct()).isEqualByComparingTo("0");
        assertThat(report.byScoreBucket().get("80-84").wins()).isOne();
        assertThat(report.byScoreBucket().get("90+").losses()).isOne();
        assertThat(report.byScoreBucket().get("<80").pending()).isOne();
        assertThat(report.byScoreBucket().get("85-89").getWinRatePct()).isNull();
        assertThat(report.bySetupType().get("BREAKOUT").getSamples()).isEqualTo(3);
        assertThat(report.byNewsState().get("QUIET").getWinRateDenominator()).isEqualTo(2);
        assertThat(report.total().getWinRatePct()).isEqualByComparingTo("50");
        assertThat(service.stats("bob", 2, null).total().wins()).isOne();
        var all = service.stats("alice", 2, null);
        assertThat(all.total().pending()).isEqualTo(2);

        when(market.historicalCandlesBefore("ETH-USDT-SWAP", "1m", at.plusSeconds(1800), Duration.ofSeconds(3)))
                .thenReturn(quietWindow(at));
        service.settleExpired();
        assertThat(service.stats("alice", 2, null).total()).isEqualTo(new DirectionSignalAuditService.Counts(1, 1, 1, 1));
        verify(market, times(1)).historicalCandlesBefore(SYMBOL, "1m", at.plusSeconds(1800), Duration.ofSeconds(3));
    }

    @Test void rejectedInsertDoesNotRollBackTheCallingTransaction(@Autowired DirectionSignalAuditRepository audit,
            @Autowired TradingAgentRepository agents, @Autowired PlatformTransactionManager manager) {
        var service = new DirectionSignalAuditService(audit, mock(OkxMarketService.class), true);
        var caller = new TransactionTemplate(manager);
        caller.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        long id = caller.execute(status -> {
            long created = owner("isolation", agents);
            service.record(signal(created, null, "LONG", "LONG", 80, START)); // violates symbol NOT NULL
            return created;
        });
        assertThat(agents.findById(id)).isPresent();
    }

    @Test void storedEvaluationWindowDeterminesExpiryAndHistoricalPagination(
            @Autowired DirectionSignalAuditRepository audit, @Autowired TradingAgentRepository agents,
            @Autowired JdbcTemplate jdbc) {
        long agent = owner("custom-window", agents);
        var market = mock(OkxMarketService.class);
        var service = new DirectionSignalAuditService(audit, market, true);
        Instant now = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES);
        Instant shortAt = now.minusSeconds(600);
        Instant longAt = now.minusSeconds(7200);
        service.record(signal(agent, "SHORT-WINDOW", "LONG", "LONG", 80, shortAt));
        service.record(signal(agent, "LONG-WINDOW", "LONG", "LONG", 85, longAt));
        jdbc.update("update direction_signal_audit set eval_window_minutes = 5 where agent_id = ? and symbol = 'SHORT-WINDOW'", agent);
        jdbc.update("update direction_signal_audit set eval_window_minutes = 105 where agent_id = ? and symbol = 'LONG-WINDOW'", agent);
        var longBars = new ArrayList<ContractCandle>();
        for (int i = 0; i < 105; i++) longBars.add(bar(longAt.plusSeconds(60L * i), "100.10", "99.90"));
        longBars.set(0, bar(longAt, "100.60", "99.90"));
        Duration timeout = Duration.ofSeconds(3);
        when(market.historicalCandlesBefore("SHORT-WINDOW", "1m", shortAt.plusSeconds(300), timeout))
                .thenReturn(quietWindow(shortAt).subList(0, 5));
        when(market.historicalCandlesBefore("LONG-WINDOW", "1m", longAt.plusSeconds(6300), timeout))
                .thenReturn(longBars.subList(5, 105));
        when(market.historicalCandlesBefore("LONG-WINDOW", "1m", longAt.plusSeconds(300), timeout))
                .thenReturn(longBars.subList(0, 5));
        service.settleExpired();
        assertThat(service.stats("custom-window", 3, null).total())
                .isEqualTo(new DirectionSignalAuditService.Counts(0, 1, 0, 1));
        Long id = jdbc.queryForObject("select id from direction_signal_audit where agent_id = ? and symbol = 'LONG-WINDOW'", Long.class, agent);
        assertThat(audit.settle(id, "LOSS", BigDecimal.ZERO, BigDecimal.ZERO, now)).isZero();
    }

    private static DirectionSignalAuditService.Settlement measure(String direction, List<ContractCandle> bars) {
        return DirectionSignalAuditService.measure(direction, ENTRY, TARGET, START, START.plusSeconds(1800), bars)
                .orElseThrow();
    }

    private static List<ContractCandle> quietWindow(Instant start) {
        List<ContractCandle> result = new ArrayList<>();
        for (int i = 0; i < 30; i++) result.add(bar(start.plusSeconds(i * 60L), "100.1", "99.9"));
        return result;
    }

    private static ContractCandle bar(Instant at, String high, String low) {
        return new ContractCandle(at, ENTRY, new BigDecimal(high), new BigDecimal(low), ENTRY, BigDecimal.ONE);
    }

    private static long owner(String user, TradingAgentRepository agents) {
        var agent = new TradingAgentEntity();
        agent.setUserName(user);
        agent.setName(user);
        agent.setCreatedAt(Instant.now());
        agent.setUpdatedAt(agent.getCreatedAt());
        return agents.saveAndFlush(agent).getId();
    }

    private static DirectionSignalAuditService.Evaluation signal(long id, String symbol, String candidate,
                                                                 String result, double score, Instant at) {
        return new DirectionSignalAuditService.Evaluation(id, symbol, candidate, result, null, "BREAKOUT",
                score, 10, 20, 12.5, 15, 10, null, "QUIET", ENTRY, at);
    }
}
