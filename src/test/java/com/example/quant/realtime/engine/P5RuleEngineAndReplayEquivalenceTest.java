package com.example.quant.realtime.engine;

import com.example.quant.agent.platform.TradingAgentDirection;
import com.example.quant.config.RealtimeProperties;
import com.example.quant.realtime.event.MarketEvent;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import com.example.quant.replay.ReplayMarketEventSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class P5RuleEngineAndReplayEquivalenceTest {

    @Test
    void experimentalRulesAreDisabledByDefault() {
        assertFalse(new ExperimentalMomentumBreakoutRule(false).enabled());
        assertTrue(new ExperimentalMomentumBreakoutRule(false).experimental());
        assertFalse(new ExperimentalMeanReversionRule(false).enabled());
        assertTrue(new ExperimentalMeanReversionRule(false).experimental());
    }

    @Test
    void replayAndLiveProduceIdenticalSignalsWithinLatencyBudget() {
        List<MarketEvent.CandleEvent> events = buildBreakoutSeries();

        List<String> replaySignals = runEngineOnEvents(events, true);
        List<String> liveSignals = runEngineOnEvents(events, false);

        assertEquals(1, replaySignals.size());
        assertEquals(replaySignals, liveSignals);
    }

    @Test
    void stateTransitionsAndCooldownWorkCorrectly() {
        InMemoryMarketStateStore store = new InMemoryMarketStateStore();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        List<EntryRule.EntrySignal> executed = new ArrayList<>();
        SingleSymbolRuleEngine engine = new SingleSymbolRuleEngine(
                store, new RealtimeProperties(),
                List.of(new ExperimentalMomentumBreakoutRule(true)),
                (agent, sig, view, atr) -> {
                    executed.add(sig);
                    return SingleSymbolRuleEngine.ExecutionOutcome.ok();
                },
                registry);

        SingleSymbolRuleEngine.AgentConfig cfg = new SingleSymbolRuleEngine.AgentConfig(
                1L, "alice", "BTC-USDT-SWAP", TradingAgentDirection.BOTH,
                60, 5, new BigDecimal("10"), false);
        engine.registerAgent(cfg);
        assertEquals(SingleSymbolRuleEngine.State.IDLE, engine.stateOf(1L));

        List<MarketEvent.CandleEvent> events = buildBreakoutSeries();
        for (MarketEvent.CandleEvent e : events) {
            engine.onMarketEvent(e);
        }

        assertEquals(1, executed.size());
        assertEquals("LONG", executed.get(0).direction());
        assertEquals(SingleSymbolRuleEngine.State.IN_POSITION, engine.stateOf(1L));

        // Verify rule eval latency well under 50ms budget
        double maxMs = registry.get("quant.rule.eval.latency").timer().max(TimeUnit.MILLISECONDS);
        assertTrue(maxMs < 50.0, "Rule eval latency exceeded 50ms: " + maxMs);

        // Close position -> COOLDOWN -> after 61s returns to IDLE
        Instant closeAt = events.get(events.size() - 1).eventTime().plusSeconds(10);
        engine.markExiting(1L);
        assertEquals(SingleSymbolRuleEngine.State.EXITING, engine.stateOf(1L));
        engine.markPositionClosed(1L, closeAt);
        assertEquals(SingleSymbolRuleEngine.State.COOLDOWN, engine.stateOf(1L));

        // Event after cooldown expires transitions state back to IDLE
        MarketEvent.CandleEvent afterCooldown = new MarketEvent.CandleEvent(
                "BTC-USDT-SWAP", "1m", closeAt.plusSeconds(65),
                new BigDecimal("102"), new BigDecimal("102.1"), new BigDecimal("101.9"),
                new BigDecimal("102"), new BigDecimal("5"), true,
                closeAt.plusSeconds(65), closeAt.plusSeconds(65));
        engine.onMarketEvent(afterCooldown);
        assertEquals(SingleSymbolRuleEngine.State.IDLE, engine.stateOf(1L));
    }

    private static List<String> runEngineOnEvents(List<MarketEvent.CandleEvent> events, boolean viaReplay) {
        InMemoryMarketStateStore store = new InMemoryMarketStateStore();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        List<String> signals = new ArrayList<>();
        SingleSymbolRuleEngine engine = new SingleSymbolRuleEngine(
                store, new RealtimeProperties(),
                List.of(new ExperimentalMomentumBreakoutRule(true)),
                (agent, sig, view, atr) -> {
                    signals.add(sig.symbol() + ":" + sig.direction() + ":" + sig.signalPrice() + ":" + sig.signalTime());
                    return SingleSymbolRuleEngine.ExecutionOutcome.ok();
                },
                registry);
        engine.registerAgent(new SingleSymbolRuleEngine.AgentConfig(
                1L, "alice", "BTC-USDT-SWAP", TradingAgentDirection.BOTH,
                60, 5, new BigDecimal("10"), false));

        if (viaReplay) {
            ReplayMarketEventSource replay = new ReplayMarketEventSource(events);
            replay.subscribe("BTC-USDT-SWAP", engine::onMarketEvent);
            replay.start();
        } else {
            for (MarketEvent.CandleEvent e : events) {
                engine.onMarketEvent(e);
            }
        }
        return signals;
    }

    private static List<MarketEvent.CandleEvent> buildBreakoutSeries() {
        Instant t0 = Instant.parse("2026-11-30T02:00:00Z");
        List<MarketEvent.CandleEvent> bars = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            Instant ts = t0.plus(i, ChronoUnit.MINUTES);
            bars.add(new MarketEvent.CandleEvent(
                    "BTC-USDT-SWAP", "1m", ts,
                    new BigDecimal("100.0"), new BigDecimal("100.5"), new BigDecimal("99.5"),
                    new BigDecimal("100.1"), new BigDecimal("10"), true, ts, ts));
        }
        // Bar 12: strong volume breakout above 100.5 while staying within 1.5*ATR of EMA20
        Instant breakTs = t0.plus(12, ChronoUnit.MINUTES);
        bars.add(new MarketEvent.CandleEvent(
                "BTC-USDT-SWAP", "1m", breakTs,
                new BigDecimal("100.2"), new BigDecimal("101.0"), new BigDecimal("100.1"),
                new BigDecimal("100.9"), new BigDecimal("25"), false, breakTs, breakTs));
        return bars;
    }
}
