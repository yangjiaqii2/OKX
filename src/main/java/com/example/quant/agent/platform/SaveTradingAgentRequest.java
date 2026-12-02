package com.example.quant.agent.platform;

import java.math.BigDecimal;
import java.util.Map;

public record SaveTradingAgentRequest(
        Long id,
        String name,
        String templateCode,
        String runMode,
        Long llmProfileId,
        BigDecimal allocatedBudgetUsdt,
        Integer maxOpenPositions,
        Integer maxLeverage,
        Integer minTotalScore,
        Integer minFinalRankScore,
        BigDecimal maxSingleLossPct,
        BigDecimal maxDailyLossPct,
        String directionPreference,
        String symbolWhitelist,
        String symbolBlacklist,
        String systemPrompt,
        Boolean toolCallingEnabled,
        Integer evalIntervalMinutes,
        String symbol,
        BigDecimal tpPct,
        BigDecimal slPct,
        Map<String, String> exitPolicyOverrides,
        AgentEntryDirection entryDirection
) {
    public SaveTradingAgentRequest(
            Long id, String name, String templateCode, String runMode, Long llmProfileId,
            BigDecimal allocatedBudgetUsdt, Integer maxOpenPositions, Integer maxLeverage,
            Integer minTotalScore, Integer minFinalRankScore, BigDecimal maxSingleLossPct,
            BigDecimal maxDailyLossPct, String directionPreference, String symbolWhitelist,
            String symbolBlacklist, String systemPrompt, Boolean toolCallingEnabled,
            Integer evalIntervalMinutes, String symbol, BigDecimal tpPct, BigDecimal slPct
    ) {
        this(id, name, templateCode, runMode, llmProfileId, allocatedBudgetUsdt, maxOpenPositions,
                maxLeverage, minTotalScore, minFinalRankScore, maxSingleLossPct, maxDailyLossPct,
                directionPreference, symbolWhitelist, symbolBlacklist, systemPrompt, toolCallingEnabled,
                evalIntervalMinutes, symbol, tpPct, slPct, null, null);
    }

    public SaveTradingAgentRequest(
            Long id, String name, String templateCode, String runMode, Long llmProfileId,
            BigDecimal allocatedBudgetUsdt, Integer maxOpenPositions, Integer maxLeverage,
            Integer minTotalScore, Integer minFinalRankScore, BigDecimal maxSingleLossPct,
            BigDecimal maxDailyLossPct, String directionPreference, String symbolWhitelist,
            String symbolBlacklist, String systemPrompt
    ) {
        this(id, name, templateCode, runMode, llmProfileId, allocatedBudgetUsdt, maxOpenPositions,
                maxLeverage, minTotalScore, minFinalRankScore, maxSingleLossPct, maxDailyLossPct,
                directionPreference, symbolWhitelist, symbolBlacklist, systemPrompt, true, 1,
                null, null, null);
    }

    public SaveTradingAgentRequest(
            Long id, String name, String templateCode, String runMode, Long llmProfileId,
            BigDecimal allocatedBudgetUsdt, Integer maxOpenPositions, Integer maxLeverage,
            Integer minTotalScore, Integer minFinalRankScore, BigDecimal maxSingleLossPct,
            BigDecimal maxDailyLossPct, String directionPreference, String symbolWhitelist,
            String symbolBlacklist, String systemPrompt, Boolean toolCallingEnabled
    ) {
        this(id, name, templateCode, runMode, llmProfileId, allocatedBudgetUsdt, maxOpenPositions,
                maxLeverage, minTotalScore, minFinalRankScore, maxSingleLossPct, maxDailyLossPct,
                directionPreference, symbolWhitelist, symbolBlacklist, systemPrompt, toolCallingEnabled, 1,
                null, null, null);
    }

    public SaveTradingAgentRequest(
            Long id, String name, String templateCode, String runMode, Long llmProfileId,
            BigDecimal allocatedBudgetUsdt, Integer maxOpenPositions, Integer maxLeverage,
            Integer minTotalScore, Integer minFinalRankScore, BigDecimal maxSingleLossPct,
            BigDecimal maxDailyLossPct, String directionPreference, String symbolWhitelist,
            String symbolBlacklist, String systemPrompt, Boolean toolCallingEnabled,
            Integer evalIntervalMinutes
    ) {
        this(id, name, templateCode, runMode, llmProfileId, allocatedBudgetUsdt, maxOpenPositions,
                maxLeverage, minTotalScore, minFinalRankScore, maxSingleLossPct, maxDailyLossPct,
                directionPreference, symbolWhitelist, symbolBlacklist, systemPrompt, toolCallingEnabled,
                evalIntervalMinutes, null, null, null);
    }
}
