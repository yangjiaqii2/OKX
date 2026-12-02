package com.example.quant.config;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 单币 Agent 实时交易模式配置（默认关闭，仅允许 DEMO 模拟盘）。
 * 流动性硬校验阈值对齐现有 {@code quant.agent.market.*}（2M USDT / 8 bps / 5000 USDT）。
 */
@Validated
@ConfigurationProperties(prefix = "quant.single-symbol", ignoreUnknownFields = false)
public class SingleSymbolProperties {
    private Map<String, String> exitDefaults = new LinkedHashMap<>();
    private Map<String, Map<String, String>> exitSymbols = new LinkedHashMap<>();

    public Map<String, String> getExitDefaults() { return exitDefaults; }
    public void setExitDefaults(Map<String, String> values) { exitDefaults = values; }
    public Map<String, Map<String, String>> getExitSymbols() { return exitSymbols; }
    public void setExitSymbols(Map<String, Map<String, String>> values) { exitSymbols = values; }

    private boolean enabled = false;
    private TradingMode allowedTradingMode = TradingMode.DEMO;
    private int maxActiveAgents = 10;
    private int bindDefaultTtlMinutes = 180;
    private BindLiquidityCheck bindLiquidityCheck = new BindLiquidityCheck();
    private AutoUnbind autoUnbind = new AutoUnbind();

    public boolean enabled() { return enabled; }
    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }

    public TradingMode allowedTradingMode() { return allowedTradingMode; }
    public TradingMode getAllowedTradingMode() { return allowedTradingMode; }
    public void setAllowedTradingMode(TradingMode allowedTradingMode) {
        this.allowedTradingMode = allowedTradingMode == null ? TradingMode.DEMO : allowedTradingMode;
    }

    public int maxActiveAgents() { return maxActiveAgents; }
    public int getMaxActiveAgents() { return maxActiveAgents; }
    public void setMaxActiveAgents(int maxActiveAgents) { this.maxActiveAgents = Math.max(1, maxActiveAgents); }

    public int bindDefaultTtlMinutes() { return bindDefaultTtlMinutes; }
    public int getBindDefaultTtlMinutes() { return bindDefaultTtlMinutes; }
    public void setBindDefaultTtlMinutes(int bindDefaultTtlMinutes) {
        this.bindDefaultTtlMinutes = Math.max(5, bindDefaultTtlMinutes);
    }

    public BindLiquidityCheck bindLiquidityCheck() { return bindLiquidityCheck; }
    public BindLiquidityCheck getBindLiquidityCheck() { return bindLiquidityCheck; }
    public void setBindLiquidityCheck(BindLiquidityCheck bindLiquidityCheck) {
        this.bindLiquidityCheck = bindLiquidityCheck == null ? new BindLiquidityCheck() : bindLiquidityCheck;
    }

    public AutoUnbind autoUnbind() { return autoUnbind; }
    public AutoUnbind getAutoUnbind() { return autoUnbind; }
    public void setAutoUnbind(AutoUnbind autoUnbind) {
        this.autoUnbind = autoUnbind == null ? new AutoUnbind() : autoUnbind;
    }

    public static class BindLiquidityCheck {
        /** 对齐 quant.agent.market.min-volume-24h-usdt (2,000,000 USDT) */
        private BigDecimal min24hVolumeUsdt = new BigDecimal("2000000");
        /** 对齐 quant.agent.market.max-spread-bps (8 bps) */
        private BigDecimal maxSpreadBps = new BigDecimal("8");
        /** 对齐 quant.agent.market.min-depth-usdt (5,000 USDT) */
        private BigDecimal minDepthUsdt = new BigDecimal("5000");

        public BigDecimal min24hVolumeUsdt() { return min24hVolumeUsdt; }
        public BigDecimal getMin24hVolumeUsdt() { return min24hVolumeUsdt; }
        public void setMin24hVolumeUsdt(BigDecimal min24hVolumeUsdt) { this.min24hVolumeUsdt = min24hVolumeUsdt; }
        public BigDecimal maxSpreadBps() { return maxSpreadBps; }
        public BigDecimal getMaxSpreadBps() { return maxSpreadBps; }
        public void setMaxSpreadBps(BigDecimal maxSpreadBps) { this.maxSpreadBps = maxSpreadBps; }
        public BigDecimal minDepthUsdt() { return minDepthUsdt; }
        public BigDecimal getMinDepthUsdt() { return minDepthUsdt; }
        public void setMinDepthUsdt(BigDecimal minDepthUsdt) { this.minDepthUsdt = minDepthUsdt; }
    }

    public static class AutoUnbind {
        private int noSignalHours = 3;
        private boolean onDailyLossLimit = true;
        private boolean onSymbolDroppedFromRecommendation = false;

        public int noSignalHours() { return noSignalHours; }
        public int getNoSignalHours() { return noSignalHours; }
        public void setNoSignalHours(int noSignalHours) { this.noSignalHours = Math.max(1, noSignalHours); }
        public boolean onDailyLossLimit() { return onDailyLossLimit; }
        public boolean isOnDailyLossLimit() { return onDailyLossLimit; }
        public void setOnDailyLossLimit(boolean onDailyLossLimit) { this.onDailyLossLimit = onDailyLossLimit; }
        public boolean onSymbolDroppedFromRecommendation() { return onSymbolDroppedFromRecommendation; }
        public boolean isOnSymbolDroppedFromRecommendation() { return onSymbolDroppedFromRecommendation; }
        public void setOnSymbolDroppedFromRecommendation(boolean val) { this.onSymbolDroppedFromRecommendation = val; }
    }
}
