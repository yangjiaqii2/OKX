package com.example.quant.agent.platform;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "quant_trading_agent")
public class TradingAgentEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @jakarta.persistence.Version
    @Column(name = "revision", nullable = false)
    private long revision;

    long getRevision() { return revision; }
    void setRevision(long revision) { this.revision = revision; }

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "archived_exchange_mode", length = 16)
    private String archivedExchangeMode;

    String getArchivedExchangeMode() { return archivedExchangeMode; }
    void setArchivedExchangeMode(String mode) { archivedExchangeMode = mode; }

    public Instant getArchivedAt() { return archivedAt; }
    void setArchivedAt(Instant at) { archivedAt = at; }

    @Column(name = "user_name", nullable = false, length = 128)
    private String userName;

    @Column(name = "name", nullable = false, length = 128)
    private String name;

    @Column(name = "template_code", nullable = false, length = 32)
    private String templateCode = TradingAgentTemplate.TREND_BALANCED.name();

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private TradingAgentStatus status = TradingAgentStatus.PAUSED;

    @Enumerated(EnumType.STRING)
    @Column(name = "run_mode", nullable = false, length = 32)
    private TradingAgentRunMode runMode = TradingAgentRunMode.PAPER;

    @Column(name = "llm_profile_id")
    private Long llmProfileId;

    @Column(name = "allocated_budget_usdt", nullable = false, precision = 18, scale = 4)
    private BigDecimal allocatedBudgetUsdt = new BigDecimal("100");

    @Column(name = "cumulative_realized_pnl_usdt", nullable = false, precision = 18, scale = 4)
    private BigDecimal cumulativeRealizedPnlUsdt = BigDecimal.ZERO;

    @Column(name = "cumulative_fee_usdt", nullable = false, precision = 18, scale = 4)
    private BigDecimal cumulativeFeeUsdt = BigDecimal.ZERO;

    @Column(name = "max_open_positions", nullable = false)
    private int maxOpenPositions = 2;

    @Column(name = "max_leverage", nullable = false)
    private int maxLeverage = 5;

    @Column(name = "min_total_score", nullable = false)
    private int minTotalScore = 60;

    @Column(name = "min_final_rank_score", nullable = false)
    private int minFinalRankScore = 60;

    @Column(name = "max_single_loss_pct", nullable = false, precision = 6, scale = 3)
    private BigDecimal maxSingleLossPct = new BigDecimal("1.5");

    @Column(name = "max_daily_loss_pct", nullable = false, precision = 6, scale = 3)
    private BigDecimal maxDailyLossPct = new BigDecimal("4.0");

    @Enumerated(EnumType.STRING)
    @Column(name = "direction_preference", nullable = false, length = 16)
    private TradingAgentDirection directionPreference = TradingAgentDirection.BOTH;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_direction", nullable = false, length = 8)
    private AgentEntryDirection entryDirection = AgentEntryDirection.FOLLOW;

    public AgentEntryDirection getEntryDirection() { return entryDirection; }
    public void setEntryDirection(AgentEntryDirection value) { entryDirection = value; }

    @Column(name = "symbol_whitelist", nullable = false, length = 512)
    private String symbolWhitelist = "";

    @Column(name = "symbol_blacklist", nullable = false, length = 512)
    private String symbolBlacklist = "";

    @Column(name = "system_prompt", columnDefinition = "TEXT")
    private String systemPrompt = "";

    @Column(name = "tool_calling_enabled", nullable = false)
    private boolean toolCallingEnabled = true;

    @Column(name = "eval_interval_minutes", nullable = false)
    private int evalIntervalMinutes = 5;

    @Enumerated(EnumType.STRING)
    @Column(name = "mode", nullable = false, length = 32)
    private TradingAgentMode mode = TradingAgentMode.MULTI_SYMBOL;

    @Column(name = "symbol", length = 64)
    private String symbol;

    @Column(name = "active_symbol", length = 64)
    private String activeSymbol;

    @Column(name = "bound_at")
    private Instant boundAt;

    @Column(name = "bind_expires_at")
    private Instant bindExpiresAt;

    @Column(name = "bind_source", length = 32)
    private String bindSource;

    @Column(name = "bind_snapshot_id")
    private Long bindSnapshotId;

    @Column(name = "bind_snapshot_rank")
    private Integer bindSnapshotRank;

    @Column(name = "exit_policy_overrides", columnDefinition = "TEXT")
    private String exitPolicyOverrides;

    public String getExitPolicyOverrides() { return exitPolicyOverrides; }
    public void setExitPolicyOverrides(String value) { exitPolicyOverrides = value; }

    @Column(name = "tp_pct", precision = 8, scale = 4)
    private BigDecimal tpPct;

    @Column(name = "tp_atr_mult", precision = 8, scale = 4)
    private BigDecimal tpAtrMult;

    @Column(name = "sl_pct", precision = 8, scale = 4)
    private BigDecimal slPct;

    @Column(name = "sl_atr_mult", precision = 8, scale = 4)
    private BigDecimal slAtrMult;

    @Column(name = "max_hold_minutes")
    private Integer maxHoldMinutes;

    @Column(name = "cooldown_seconds", nullable = false)
    private int cooldownSeconds = 60;

    @Column(name = "signal_ttl_seconds", nullable = false)
    private int signalTtlSeconds = 5;

    @Column(name = "exit_only", nullable = false)
    private boolean exitOnly = false;

    @Column(name = "version_no", nullable = false)
    private int versionNo = 1;

    @Column(name = "last_decision", length = 32)
    private String lastDecision;

    @Column(name = "last_summary", length = 512)
    private String lastSummary;

    @Column(name = "last_error_code", length = 128)
    private String lastErrorCode;

    @Column(name = "last_run_at")
    private Instant lastRunAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "next_trade_at")
    private Instant nextTradeAt;

    @Column(name = "pending_entry_json", length = 2000)
    private String pendingEntryJson;

    public String getPendingEntryJson() { return pendingEntryJson; }
    public void setPendingEntryJson(String value) { this.pendingEntryJson = value; }

    @Column(name = "active_order_id", length = 64)
    private String activeOrderId;

    @Column(name = "active_position_side", length = 16)
    private String activePositionSide;

    @Column(name = "active_entry_price", precision = 20, scale = 8)
    private BigDecimal activeEntryPrice;

    @Column(name = "active_contract_size", precision = 20, scale = 8)
    private BigDecimal activeContractSize;

    @Column(name = "active_margin_usdt", precision = 18, scale = 4)
    private BigDecimal activeMarginUsdt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getTemplateCode() { return templateCode; }
    public void setTemplateCode(String templateCode) { this.templateCode = templateCode; }
    public TradingAgentStatus getStatus() { return status; }
    public void setStatus(TradingAgentStatus status) { this.status = status; }
    public TradingAgentRunMode getRunMode() { return runMode; }
    public void setRunMode(TradingAgentRunMode runMode) { this.runMode = runMode; }
    public Long getLlmProfileId() { return llmProfileId; }
    public void setLlmProfileId(Long llmProfileId) { this.llmProfileId = llmProfileId; }
    public BigDecimal getAllocatedBudgetUsdt() { return allocatedBudgetUsdt; }
    public void setAllocatedBudgetUsdt(BigDecimal allocatedBudgetUsdt) { this.allocatedBudgetUsdt = allocatedBudgetUsdt; }
    public int getMaxOpenPositions() { return maxOpenPositions; }
    public void setMaxOpenPositions(int maxOpenPositions) { this.maxOpenPositions = maxOpenPositions; }
    public int getMaxLeverage() { return maxLeverage; }
    public void setMaxLeverage(int maxLeverage) { this.maxLeverage = maxLeverage; }
    public int getMinTotalScore() { return minTotalScore; }
    public void setMinTotalScore(int minTotalScore) { this.minTotalScore = minTotalScore; }
    public int getMinFinalRankScore() { return minFinalRankScore; }
    public void setMinFinalRankScore(int minFinalRankScore) { this.minFinalRankScore = minFinalRankScore; }
    public BigDecimal getMaxSingleLossPct() { return maxSingleLossPct; }
    public void setMaxSingleLossPct(BigDecimal maxSingleLossPct) { this.maxSingleLossPct = maxSingleLossPct; }
    public BigDecimal getMaxDailyLossPct() { return maxDailyLossPct; }
    public void setMaxDailyLossPct(BigDecimal maxDailyLossPct) { this.maxDailyLossPct = maxDailyLossPct; }
    public TradingAgentDirection getDirectionPreference() { return directionPreference; }
    public void setDirectionPreference(TradingAgentDirection directionPreference) { this.directionPreference = directionPreference; }
    public String getSymbolWhitelist() { return symbolWhitelist; }
    public void setSymbolWhitelist(String symbolWhitelist) { this.symbolWhitelist = symbolWhitelist; }
    public String getSymbolBlacklist() { return symbolBlacklist; }
    public void setSymbolBlacklist(String symbolBlacklist) { this.symbolBlacklist = symbolBlacklist; }
    public String getSystemPrompt() { return systemPrompt; }
    public void setSystemPrompt(String systemPrompt) { this.systemPrompt = systemPrompt; }
    public boolean isToolCallingEnabled() { return toolCallingEnabled; }
    public void setToolCallingEnabled(boolean toolCallingEnabled) { this.toolCallingEnabled = toolCallingEnabled; }
    public int getEvalIntervalMinutes() { return evalIntervalMinutes; }
    public void setEvalIntervalMinutes(int evalIntervalMinutes) { this.evalIntervalMinutes = evalIntervalMinutes; }
    public int getVersionNo() { return versionNo; }
    public void setVersionNo(int versionNo) { this.versionNo = versionNo; }
    public String getLastDecision() { return lastDecision; }
    public void setLastDecision(String lastDecision) { this.lastDecision = lastDecision; }
    public String getLastSummary() { return lastSummary; }
    public void setLastSummary(String lastSummary) { this.lastSummary = lastSummary; }
    public String getLastErrorCode() { return lastErrorCode; }
    public void setLastErrorCode(String lastErrorCode) { this.lastErrorCode = lastErrorCode; }
    public Instant getLastRunAt() { return lastRunAt; }
    public void setLastRunAt(Instant lastRunAt) { this.lastRunAt = lastRunAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
    public TradingAgentMode getMode() { return mode == null ? TradingAgentMode.MULTI_SYMBOL : mode; }
    public void setMode(TradingAgentMode mode) { this.mode = mode == null ? TradingAgentMode.MULTI_SYMBOL : mode; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public String getActiveSymbol() { return activeSymbol; }
    public void setActiveSymbol(String activeSymbol) { this.activeSymbol = activeSymbol; }
    public Instant getBoundAt() { return boundAt; }
    public void setBoundAt(Instant boundAt) { this.boundAt = boundAt; }
    public Instant getBindExpiresAt() { return bindExpiresAt; }
    public void setBindExpiresAt(Instant bindExpiresAt) { this.bindExpiresAt = bindExpiresAt; }
    public String getBindSource() { return bindSource; }
    public void setBindSource(String bindSource) { this.bindSource = bindSource; }
    public Long getBindSnapshotId() { return bindSnapshotId; }
    public void setBindSnapshotId(Long bindSnapshotId) { this.bindSnapshotId = bindSnapshotId; }
    public Integer getBindSnapshotRank() { return bindSnapshotRank; }
    public void setBindSnapshotRank(Integer bindSnapshotRank) { this.bindSnapshotRank = bindSnapshotRank; }
    public BigDecimal getTpPct() { return tpPct; }
    public void setTpPct(BigDecimal tpPct) { this.tpPct = tpPct; }
    public BigDecimal getTpAtrMult() { return tpAtrMult; }
    public void setTpAtrMult(BigDecimal tpAtrMult) { this.tpAtrMult = tpAtrMult; }
    public BigDecimal getSlPct() { return slPct; }
    public void setSlPct(BigDecimal slPct) { this.slPct = slPct; }
    public BigDecimal getSlAtrMult() { return slAtrMult; }
    public void setSlAtrMult(BigDecimal slAtrMult) { this.slAtrMult = slAtrMult; }
    public Integer getMaxHoldMinutes() { return maxHoldMinutes; }
    public void setMaxHoldMinutes(Integer maxHoldMinutes) { this.maxHoldMinutes = maxHoldMinutes; }
    public int getCooldownSeconds() { return cooldownSeconds; }
    public void setCooldownSeconds(int cooldownSeconds) { this.cooldownSeconds = cooldownSeconds; }
    public int getSignalTtlSeconds() { return signalTtlSeconds; }
    public void setSignalTtlSeconds(int signalTtlSeconds) { this.signalTtlSeconds = signalTtlSeconds; }
    public boolean isExitOnly() { return exitOnly; }
    public void setExitOnly(boolean exitOnly) { this.exitOnly = exitOnly; }

    public BigDecimal getCumulativeRealizedPnlUsdt() {
        return cumulativeRealizedPnlUsdt == null ? BigDecimal.ZERO : cumulativeRealizedPnlUsdt;
    }

    public void setCumulativeRealizedPnlUsdt(BigDecimal cumulativeRealizedPnlUsdt) {
        this.cumulativeRealizedPnlUsdt = cumulativeRealizedPnlUsdt == null ? BigDecimal.ZERO : cumulativeRealizedPnlUsdt;
    }

    public BigDecimal getCumulativeFeeUsdt() {
        return cumulativeFeeUsdt == null ? BigDecimal.ZERO : cumulativeFeeUsdt;
    }

    public void setCumulativeFeeUsdt(BigDecimal cumulativeFeeUsdt) {
        this.cumulativeFeeUsdt = cumulativeFeeUsdt == null ? BigDecimal.ZERO : cumulativeFeeUsdt;
    }

    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getNextTradeAt() { return nextTradeAt; }
    public void setNextTradeAt(Instant nextTradeAt) { this.nextTradeAt = nextTradeAt; }
    public String getActiveOrderId() { return activeOrderId; }
    public void setActiveOrderId(String activeOrderId) { this.activeOrderId = activeOrderId; }
    public String getActivePositionSide() { return activePositionSide; }
    public void setActivePositionSide(String activePositionSide) { this.activePositionSide = activePositionSide; }
    public BigDecimal getActiveEntryPrice() { return activeEntryPrice; }
    public void setActiveEntryPrice(BigDecimal activeEntryPrice) { this.activeEntryPrice = activeEntryPrice; }
    public BigDecimal getActiveContractSize() { return activeContractSize; }
    public void setActiveContractSize(BigDecimal activeContractSize) { this.activeContractSize = activeContractSize; }
    public BigDecimal getActiveMarginUsdt() { return activeMarginUsdt; }
    public void setActiveMarginUsdt(BigDecimal activeMarginUsdt) { this.activeMarginUsdt = activeMarginUsdt; }

    /**
     * 当前剩余净值 = 固定初始保证金 + 累计已实现盈亏。
     */
    public BigDecimal currentEquityUsdt() {
        BigDecimal base = allocatedBudgetUsdt == null ? BigDecimal.ZERO : allocatedBudgetUsdt;
        return base.add(getCumulativeRealizedPnlUsdt());
    }

    /**
     * 下一次开仓保证金 = min(固定初始保证金, 当前剩余净值)；净值 <= 0 时返回 0（应自动暂停）。
     */
    public BigDecimal nextOrderMarginUsdt() {
        BigDecimal equity = currentEquityUsdt();
        if (equity.signum() <= 0) {
            return BigDecimal.ZERO;
        }
        BigDecimal base = allocatedBudgetUsdt == null ? BigDecimal.ZERO : allocatedBudgetUsdt;
        return equity.min(base);
    }

    public void clearActivePosition() {
        this.activeOrderId = null;
        this.activePositionSide = null;
        this.activeEntryPrice = null;
        this.activeContractSize = null;
        this.activeMarginUsdt = null;
    }
}
