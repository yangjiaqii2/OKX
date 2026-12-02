package com.example.quant.agent.platform;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Current-account report of configured fallback stops that will widen to meet the cost floor. */
public record ExitCostMigrationReport(Instant generatedAt, int scannedAgents, int filteredAgents,
                                      List<FilteredAgent> agents) {
    public record FilteredAgent(Long agentId, String name, String symbol, BigDecimal rPct, BigDecimal feePct,
                                String feeSource, BigDecimal slipPct, String slipSource, BigDecimal costPct,
                                BigDecimal requiredRPct, BigDecimal recommendedRPct, String reason) {}

    static ExitCostMigrationReport forAgents(List<TradingAgentEntity> agents, ExitPolicyResolver resolver) {
        int scanned = 0;
        var rows = new ArrayList<FilteredAgent>();
        for (var agent : agents) {
            String symbol = agent.getActiveSymbol();
            if (agent.getMode() != TradingAgentMode.SINGLE_SYMBOL || agent.getRunMode() != TradingAgentRunMode.AUTO
                    || symbol == null || symbol.isBlank()) continue;
            scanned++;
            var resolved = resolver.describeForAccount(agent, symbol);
            ExitPolicy policy = resolved.policy();
            BigDecimal cost = policy.costFraction().movePointRight(2);
            BigDecimal required = policy.minimumRiskFraction().movePointRight(2);
            if (policy.rPct().compareTo(required) >= 0) continue;
            rows.add(new FilteredAgent(agent.getId(), agent.getName(), symbol, policy.rPct(), policy.feePct(),
                    policy.feeSource(), policy.slipPct(), resolved.sources().get("slipPct"), cost, required,
                    required.setScale(2, RoundingMode.CEILING), "R_BELOW_THREE_TIMES_COST"));
        }
        return new ExitCostMigrationReport(Instant.now(), scanned, rows.size(), List.copyOf(rows));
    }
}
