package com.example.quant.agent.platform;

import com.example.quant.okxtrade.OkxInstrumentRulesProvider;
import com.example.quant.realtime.state.InMemoryMarketStateStore.SymbolMarketView;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The engine serializes evaluations per agent. Protection can read the pending stop on every reconcile. */
@Component
final class SingleSymbolYellowLight {
    private static final Logger log = LoggerFactory.getLogger(SingleSymbolYellowLight.class);
    private final DirectionalConfluenceScorer scorer;
    private final OkxInstrumentRulesProvider instruments;
    private final boolean enabled;
    private final ConcurrentHashMap<Long, State> states = new ConcurrentHashMap<>();

    private static final class State {
        Instant evaluated;
        boolean priorWarning;
        volatile BigDecimal stop;
    }

    record Action(double lead, BigDecimal netMove, BigDecimal stop, String closeReason) {}

    SingleSymbolYellowLight(DirectionalConfluenceScorer scorer, OkxInstrumentRulesProvider instruments,
                            @Value("${quant.direction-engine.yellow-light-enabled:true}") boolean enabled) {
        this.scorer = scorer;
        this.instruments = instruments;
        this.enabled = enabled;
    }

    BigDecimal stop(Long tradeId) {
        var state = states.get(tradeId);
        return state == null ? null : state.stop;
    }

    void clear(Long tradeId) {
        states.remove(tradeId);
    }

    Action evaluate(TradingAgentEntity agent, SingleSymbolTradeRecordEntity trade, String symbol,
                    BigDecimal live, SymbolMarketView view, Instant now, boolean isLong,
                    BigDecimal favorable, BigDecimal risk) {
        if (!enabled || now.isBefore(trade.getOpenedAt().plusSeconds(180))) return null;
        var state = states.computeIfAbsent(trade.getId(), ignored -> new State());
        if (state.evaluated != null && now.isBefore(state.evaluated.plusSeconds(30))) return null;
        state.evaluated = now;
        boolean prior = state.priorWarning;
        state.priorWarning = false;
        double lead;
        try {
            var scores = scorer.evaluate(agent, symbol, live, view, isLong ? "LONG" : "SHORT", now);
            lead = isLong ? scores.shortScore() - scores.longScore() : scores.longScore() - scores.shortScore();
        } catch (RuntimeException unavailable) {
            log.warn("Yellow-light score unavailable tradeId={} symbol={}", trade.getId(), symbol, unavailable);
            return null;
        }
        if (!Double.isFinite(lead) || lead < 15) return null;
        state.priorWarning = true;
        if (lead < 25 && !prior) return null;

        BigDecimal entry = trade.getEntryPrice();
        BigDecimal cost = entry.multiply(trade.getExitPolicyJson() == null ? new BigDecimal("0.0020")
                : ExitPolicy.fromJson(trade.getExitPolicyJson()).costFraction());
        BigDecimal net = favorable.subtract(cost);
        boolean profit = net.signum() > 0;
        BigDecimal move = profit ? cost.add(net.multiply(new BigDecimal("0.50")))
                : risk.multiply(new BigDecimal("-0.55"));
        if (!profit && favorable.compareTo(move) <= 0) {
            return lead >= 20 ? new Action(lead, net, null, "黄灯预警主动减损平仓") : null;
        }
        BigDecimal tick = instruments.rules(symbol).tickSize();
        BigDecimal minGap = tick.multiply(BigDecimal.valueOf(2));
        BigDecimal target = entry.add(isLong ? move : move.negate());
        target = target.divide(tick, 0, isLong ? RoundingMode.CEILING : RoundingMode.FLOOR).multiply(tick);
        BigDecimal clearance = isLong ? live.subtract(target) : target.subtract(live);
        if (clearance.compareTo(minGap) < 0) target = null;
        if (profit && lead >= 25) {
            BigDecimal trailGap = live.multiply(new BigDecimal("0.0006")).max(minGap);
            BigDecimal trail = isLong ? live.subtract(trailGap) : live.add(trailGap);
            trail = trail.divide(tick, 0, isLong ? RoundingMode.FLOOR : RoundingMode.CEILING).multiply(tick);
            target = SingleSymbolLadderExecution.tighter(target, trail, isLong);
        }
        if (target == null || target.signum() <= 0) return null;
        BigDecimal existing = SingleSymbolLadderExecution.tighter(trade.getSlPrice(), trade.getConfirmedStopPrice(), isLong);
        existing = SingleSymbolLadderExecution.tighter(existing, state.stop, isLong);
        if (existing != null && (isLong ? target.compareTo(existing) <= 0 : target.compareTo(existing) >= 0)) return null;
        state.stop = target;
        return new Action(lead, net, target, null);
    }
}
