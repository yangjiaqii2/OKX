package com.example.quant.realtime.engine;

import com.example.quant.agent.platform.TradingAgentDirection;
import com.example.quant.realtime.state.InMemoryMarketStateStore;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/**
 * P5 可插拔实时入场规则接口：输入纯内存行情视图，输出带版本号与条件明细的决策结果。
 */
public interface EntryRule {
    String ruleId();

    String ruleVersion();

    boolean experimental();

    boolean enabled();

    RuleEvaluation evaluate(InMemoryMarketStateStore.SymbolMarketView view, RuleContext context);

    record RuleContext(
            Long agentId,
            TradingAgentDirection directionPreference,
            Instant now,
            BigDecimal atr14,
            BigDecimal ema20,
            Duration signalTtl
    ) {
    }

    record EntrySignal(
            String symbol,
            String direction,
            BigDecimal signalPrice,
            Instant signalTime,
            Duration ttl,
            String ruleId,
            String ruleVersion,
            String reason
    ) {
        public boolean isExpired(Instant now) {
            return signalTime != null && ttl != null && now.isAfter(signalTime.plus(ttl));
        }
    }

    record RuleEvaluation(
            Optional<EntrySignal> signal,
            String ruleId,
            String ruleVersion,
            boolean experimental,
            String rejectReason,
            Map<String, Boolean> conditions
    ) {
        public static RuleEvaluation rejected(String ruleId, String ruleVersion, boolean experimental,
                                              String reason, Map<String, Boolean> conditions) {
            return new RuleEvaluation(Optional.empty(), ruleId, ruleVersion, experimental, reason,
                    conditions == null ? Map.of() : Map.copyOf(conditions));
        }

        public static RuleEvaluation triggered(EntrySignal signal, boolean experimental,
                                               Map<String, Boolean> conditions) {
            return new RuleEvaluation(Optional.of(signal), signal.ruleId(), signal.ruleVersion(),
                    experimental, null, conditions == null ? Map.of() : Map.copyOf(conditions));
        }
    }
}
