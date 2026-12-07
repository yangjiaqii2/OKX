package com.example.quant.agent.platform;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Map;

public record TradingAgentView(
        Long id,
        String name,
        String templateCode,
        String status,
        String runMode,
        Long llmProfileId,
        BigDecimal allocatedBudgetUsdt,
        int maxOpenPositions,
        int maxLeverage,
        int minTotalScore,
        int minFinalRankScore,
        BigDecimal maxDailyLossPct,
        String directionPreference,
        String symbolWhitelist,
        String symbolBlacklist,
        String systemPrompt,
        boolean toolCallingEnabled,
        int evalIntervalMinutes,
        int versionNo,
        String lastDecision,
        String lastSummary,
        String lastErrorCode,
        Instant lastRunAt,
        Instant createdAt,
        Instant updatedAt,
        String mode,
        String activeSymbol,
        BigDecimal cumulativeRealizedPnlUsdt,
        BigDecimal cumulativeFeeUsdt,
        BigDecimal currentEquityUsdt,
        BigDecimal nextOrderMarginUsdt,
        BigDecimal tpPct,
        BigDecimal slPct,
        Instant startedAt,
        Instant nextTradeAt,
        String activePositionSide,
        BigDecimal activeEntryPrice,
        BigDecimal activeContractSize,
        BigDecimal activeMarginUsdt,
        boolean exitOnly,
        Map<String, String> exitPolicyOverrides,
        ExitPolicyResolver.Resolved exitPolicy,
        AgentEntryDirection entryDirection
) {
    public static TradingAgentView from(TradingAgentEntity entity) {
        return from(entity, new ExitPolicyResolver());
    }

    public static TradingAgentView from(TradingAgentEntity entity, ExitPolicyResolver resolver) {
        return from(entity, resolver, null, List.of());
    }

    static TradingAgentView from(TradingAgentEntity entity, ExitPolicyResolver resolver,
                                 SingleSymbolTradeRecordEntity trade, List<SingleSymbolProtectionLeg> legs) {
        BigDecimal partialRealized = BigDecimal.ZERO;
        BigDecimal activeSize = entity.getActiveContractSize();
        BigDecimal activeMargin = entity.getActiveMarginUsdt();
        if (trade != null && trade.getContractSize() != null && trade.getContractSize().signum() > 0) {
            BigDecimal initialSize = trade.getContractSize();
            BigDecimal filled = BigDecimal.ZERO;
            for (var leg : legs) {
                if (leg.confirmedFill == null || leg.confirmedFill.signum() <= 0) continue;
                filled = filled.add(leg.confirmedFill);
                BigDecimal net = SingleSymbolExitAudit.realizedNetUsdt(trade, leg);
                if (net != null) partialRealized = partialRealized.add(net);
            }
            if (filled.signum() > 0 && filled.compareTo(initialSize) < 0) {
                activeSize = initialSize.subtract(filled);
                if (trade.getMarginUsdt() != null) {
                    activeMargin = trade.getMarginUsdt().multiply(activeSize).divide(initialSize, 4, RoundingMode.HALF_UP);
                }
            }
        }
        boolean fixed = entity.getMode() == TradingAgentMode.SINGLE_SYMBOL;
        return new TradingAgentView(
                entity.getId(),
                entity.getName(),
                entity.getTemplateCode(),
                entity.getStatus().name(),
                entity.getRunMode().name(),
                entity.getLlmProfileId(),
                entity.getAllocatedBudgetUsdt(),
                entity.getMaxOpenPositions(),
                entity.getMaxLeverage(),
                entity.getMinTotalScore(),
                entity.getMinFinalRankScore(),
                entity.getMaxDailyLossPct(),
                entity.getDirectionPreference().name(),
                entity.getSymbolWhitelist(),
                entity.getSymbolBlacklist(),
                entity.getSystemPrompt(),
                entity.isToolCallingEnabled(),
                entity.getEvalIntervalMinutes(),
                entity.getVersionNo(),
                entity.getLastDecision(),
                entity.getLastSummary(),
                entity.getLastErrorCode(),
                entity.getLastRunAt(),
                entity.getCreatedAt(),
                entity.getUpdatedAt(),
                entity.getMode().name(),
                entity.getActiveSymbol(),
                entity.getCumulativeRealizedPnlUsdt().add(partialRealized).setScale(4, RoundingMode.HALF_UP),
                entity.getCumulativeFeeUsdt(),
                entity.currentEquityUsdt().add(partialRealized).setScale(4, RoundingMode.HALF_UP),
                entity.nextOrderMarginUsdt(),
                entity.getTpPct(),
                entity.getSlPct(),
                entity.getStartedAt(),
                entity.getNextTradeAt(),
                entity.getActivePositionSide(),
                entity.getActiveEntryPrice(),
                activeSize,
                activeMargin,
                entity.isExitOnly(),
                fixed ? ExitPolicyResolver.overrides(entity) : null,
                fixed && entity.getRunMode() == TradingAgentRunMode.AUTO ? resolver.describe(entity, entity.getActiveSymbol()) : null,
                entity.getEntryDirection()
        );
    }
}
