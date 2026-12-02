package com.example.quant.realtime.exit;

import com.example.quant.agent.platform.TradingAgentEntity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * P6 单币 Agent 独立出场计划器：
 * <ul>
 *   <li>止盈/止损/最长持仓时间完全读取 Agent 自身配置（不再读取全局 3 腿配置）</li>
 *   <li>仅 1 腿或 2 腿止盈；小仓位无法拆分 2 腿时自动合并为单腿止盈，消除 {@code TP1_MIN_SIZE_UNEXPRESSIBLE}</li>
 * </ul>
 */
public final class SingleSymbolExitPlanner {
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal DEFAULT_SL_PCT = new BigDecimal("0.80");
    private static final BigDecimal DEFAULT_TP_PCT = new BigDecimal("1.60");
    private static final int DEFAULT_MAX_HOLD_MINUTES = 15;

    private SingleSymbolExitPlanner() {
    }

    public record TpLeg(BigDecimal price, BigDecimal size) {
    }

    public record AgentExitPlan(
            BigDecimal stopLossPrice,
            List<TpLeg> takeProfitLegs,
            int maxHoldMinutes
    ) {
    }

    public static AgentExitPlan plan(
            TradingAgentEntity agent,
            String direction,
            BigDecimal entryPrice,
            BigDecimal atr14,
            BigDecimal totalSize,
            BigDecimal minOrderSize,
            boolean splitTwoLegs
    ) {
        if (entryPrice == null || entryPrice.signum() <= 0) {
            throw new IllegalArgumentException("entryPrice must be positive");
        }
        boolean isShort = "SHORT".equalsIgnoreCase(direction) || "sell".equalsIgnoreCase(direction);

        BigDecimal slDist = resolveDistance(entryPrice, atr14,
                agent == null ? null : agent.getSlPct(),
                agent == null ? null : agent.getSlAtrMult(),
                DEFAULT_SL_PCT);
        BigDecimal tpDist = resolveDistance(entryPrice, atr14,
                agent == null ? null : agent.getTpPct(),
                agent == null ? null : agent.getTpAtrMult(),
                DEFAULT_TP_PCT);

        BigDecimal slPrice = isShort ? entryPrice.add(slDist) : entryPrice.subtract(slDist);
        BigDecimal tpFinal = isShort ? entryPrice.subtract(tpDist) : entryPrice.add(tpDist);
        BigDecimal tp1 = isShort
                ? entryPrice.subtract(tpDist.multiply(new BigDecimal("0.60")))
                : entryPrice.add(tpDist.multiply(new BigDecimal("0.60")));

        BigDecimal safeTotal = totalSize == null ? BigDecimal.ONE : totalSize;
        BigDecimal safeMin = minOrderSize == null || minOrderSize.signum() <= 0 ? BigDecimal.ZERO : minOrderSize;
        BigDecimal half = safeTotal.divide(BigDecimal.valueOf(2), 8, RoundingMode.DOWN);

        List<TpLeg> tpLegs;
        if (splitTwoLegs && half.compareTo(safeMin) >= 0 && safeTotal.subtract(half).compareTo(safeMin) >= 0) {
            tpLegs = List.of(
                    new TpLeg(tp1.setScale(8, RoundingMode.HALF_UP), half),
                    new TpLeg(tpFinal.setScale(8, RoundingMode.HALF_UP), safeTotal.subtract(half))
            );
        } else {
            // 小仓位或单腿模式自动合并为单腿止盈，彻底避免 TP1_MIN_SIZE_UNEXPRESSIBLE
            tpLegs = List.of(new TpLeg(tpFinal.setScale(8, RoundingMode.HALF_UP), safeTotal));
        }

        int holdMinutes = agent != null && agent.getMaxHoldMinutes() != null && agent.getMaxHoldMinutes() > 0
                ? agent.getMaxHoldMinutes() : DEFAULT_MAX_HOLD_MINUTES;
        return new AgentExitPlan(slPrice.setScale(8, RoundingMode.HALF_UP), tpLegs, holdMinutes);
    }

    private static BigDecimal resolveDistance(BigDecimal entryPrice, BigDecimal atr14,
                                              BigDecimal pct, BigDecimal atrMult, BigDecimal fallbackPct) {
        if (atrMult != null && atrMult.signum() > 0 && atr14 != null && atr14.signum() > 0) {
            return atr14.multiply(atrMult);
        }
        BigDecimal effectivePct = (pct != null && pct.signum() > 0) ? pct : fallbackPct;
        return entryPrice.multiply(effectivePct).divide(HUNDRED, 12, RoundingMode.HALF_UP);
    }
}
