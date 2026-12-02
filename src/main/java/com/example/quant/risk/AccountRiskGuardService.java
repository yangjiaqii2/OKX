package com.example.quant.risk;

import com.example.quant.account.dto.PositionSummary;
import com.example.quant.config.AccountRiskProperties;
import com.example.quant.system.SystemControlService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * P7 账户级风控守卫：
 * <ul>
 *   <li>总名义敞口上限（{@code accountMaxGrossExposureUsdt}）</li>
 *   <li>同向仓位数上限（{@code maxSameDirectionPositions}）</li>
 *   <li>相关性分组上限（{@code MAJORS} BTC/ETH 联动组 + {@code ALTS} 山寨组）</li>
 *   <li>计入未实现浮亏（uPnL）的日亏熔断，支持 {@code REJECT_NEW_ENTRIES} / {@code CLOSE_ONLY}</li>
 *   <li>全局 {@code kill-switch}（配置 + 运行时 API，触发时联动急停）</li>
 * </ul>
 */
@Service
public class AccountRiskGuardService {
    private static final Logger log = LoggerFactory.getLogger(AccountRiskGuardService.class);
    private static final Set<String> MAJORS = Set.of("BTC-USDT-SWAP", "ETH-USDT-SWAP");
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    public record CheckRequest(
            String symbol,
            String direction,
            BigDecimal proposedNotionalUsdt,
            BigDecimal accountEquityUsdt,
            BigDecimal todayRealizedPnlUsdt,
            List<PositionSummary> openPositions
    ) {
    }

    public record CheckDecision(
            boolean allowed,
            String rejectCode,
            String detail,
            boolean closeOnlyTriggered
    ) {
        public static CheckDecision allow() {
            return new CheckDecision(true, null, "OK", false);
        }

        public static CheckDecision reject(String code, String detail, boolean closeOnly) {
            return new CheckDecision(false, code, detail, closeOnly);
        }
    }

    private final AccountRiskProperties properties;
    private final SystemControlService systemControlService;
    private final MeterRegistry meterRegistry;
    private final AtomicBoolean runtimeKillSwitch = new AtomicBoolean(false);
    private volatile String killSwitchReason = "";

    @Autowired
    public AccountRiskGuardService(
            AccountRiskProperties properties,
            @Autowired(required = false) SystemControlService systemControlService,
            MeterRegistry meterRegistry
    ) {
        this.properties = properties == null ? new AccountRiskProperties() : properties;
        this.systemControlService = systemControlService;
        this.meterRegistry = meterRegistry;
        this.runtimeKillSwitch.set(this.properties.killSwitch());
    }

    public boolean isKillSwitchActive() {
        return runtimeKillSwitch.get()
                || properties.killSwitch()
                || (systemControlService != null && systemControlService.emergencyStopEnabled());
    }

    public void activateKillSwitch(String reason) {
        runtimeKillSwitch.set(true);
        killSwitchReason = reason == null ? "MANUAL_KILL_SWITCH" : reason;
        log.error("GLOBAL KILL-SWITCH ACTIVATED reason={}", killSwitchReason);
        incrementBlock("KILL_SWITCH_ACTIVATED");
        if (systemControlService != null) {
            try {
                systemControlService.emergencyStop();
            } catch (RuntimeException ex) {
                log.warn("Failed to sync emergencyStop with SystemControlService: {}", ex.getMessage());
            }
        }
    }

    public void deactivateKillSwitch() {
        runtimeKillSwitch.set(false);
        killSwitchReason = "";
        log.warn("Global kill-switch deactivated");
    }

    public String killSwitchReason() {
        return killSwitchReason;
    }

    public CheckDecision evaluateNewEntry(CheckRequest req) {
        if (isKillSwitchActive()) {
            incrementBlock("KILL_SWITCH_ACTIVE");
            return CheckDecision.reject("KILL_SWITCH_ACTIVE",
                    "Global kill-switch active: " + killSwitchReason, true);
        }
        if (req == null || req.symbol() == null || req.symbol().isBlank()) {
            return CheckDecision.reject("INVALID_RISK_REQUEST", "symbol required", false);
        }
        List<PositionSummary> positions = req.openPositions() == null ? List.of() : req.openPositions();
        String normSym = req.symbol().trim().toUpperCase(Locale.ROOT);
        String normDir = normalizeDir(req.direction());

        // 1. 计入未实现浮亏（uPnL）的日亏熔断
        BigDecimal totalUnrealizedPnl = BigDecimal.ZERO;
        BigDecimal existingGrossExposure = BigDecimal.ZERO;
        int sameDirCount = 0;
        int sameGroupCount = 0;
        boolean targetIsMajor = MAJORS.contains(normSym);

        for (PositionSummary pos : positions) {
            if (pos == null || !isOpen(pos.size())) continue;
            if (pos.unrealizedPnl() != null) {
                totalUnrealizedPnl = totalUnrealizedPnl.add(pos.unrealizedPnl());
            }
            BigDecimal notional = pos.notionalUsd() != null && pos.notionalUsd().signum() > 0
                    ? pos.notionalUsd().abs()
                    : estimateNotional(pos);
            existingGrossExposure = existingGrossExposure.add(notional);

            if (normDir.equals(normalizeDir(pos.posSide()))) {
                sameDirCount++;
            }
            boolean posIsMajor = pos.instId() != null && MAJORS.contains(pos.instId().trim().toUpperCase(Locale.ROOT));
            if (posIsMajor == targetIsMajor) {
                sameGroupCount++;
            }
        }

        if (req.accountEquityUsdt() != null && req.accountEquityUsdt().signum() > 0
                && properties.maxDailyLossPctWithUnrealized() != null
                && properties.maxDailyLossPctWithUnrealized().signum() > 0) {
            BigDecimal realizedPnl = req.todayRealizedPnlUsdt() == null ? BigDecimal.ZERO : req.todayRealizedPnlUsdt();
            BigDecimal combinedPnl = realizedPnl.add(totalUnrealizedPnl);
            if (combinedPnl.signum() < 0) {
                BigDecimal lossPct = combinedPnl.abs().multiply(HUNDRED)
                        .divide(req.accountEquityUsdt(), 4, RoundingMode.HALF_UP);
                if (lossPct.compareTo(properties.maxDailyLossPctWithUnrealized()) >= 0) {
                    boolean closeOnly = properties.dailyLossAction() == AccountRiskProperties.DailyLossAction.CLOSE_ONLY;
                    incrementBlock("DAILY_LOSS_WITH_UPNL_BREACHED");
                    return CheckDecision.reject("DAILY_LOSS_WITH_UPNL_BREACHED",
                            "combinedLossPct=" + lossPct + "% >= " + properties.maxDailyLossPctWithUnrealized()
                                    + "% (realized=" + realizedPnl + ", uPnL=" + totalUnrealizedPnl + ")",
                            closeOnly);
                }
            }
        }

        // 2. 账户总名义敞口上限
        BigDecimal proposed = req.proposedNotionalUsdt() == null ? BigDecimal.ZERO : req.proposedNotionalUsdt().abs();
        BigDecimal nextGross = existingGrossExposure.add(proposed);
        if (properties.accountMaxGrossExposureUsdt() != null
                && properties.accountMaxGrossExposureUsdt().signum() > 0
                && nextGross.compareTo(properties.accountMaxGrossExposureUsdt()) > 0) {
            incrementBlock("ACCOUNT_GROSS_EXPOSURE_EXCEEDED");
            return CheckDecision.reject("ACCOUNT_GROSS_EXPOSURE_EXCEEDED",
                    "grossExposure=" + nextGross + " > max=" + properties.accountMaxGrossExposureUsdt(), false);
        }

        // 3. 同向仓位数上限
        if (sameDirCount >= properties.maxSameDirectionPositions()) {
            incrementBlock("MAX_SAME_DIRECTION_POSITIONS");
            return CheckDecision.reject("MAX_SAME_DIRECTION_POSITIONS",
                    "sameDir=" + sameDirCount + " >= max=" + properties.maxSameDirectionPositions(), false);
        }

        // 4. 相关性分组上限（MAJORS / ALTS）
        int groupCap = targetIsMajor ? properties.maxMajorsGroupPositions() : properties.maxAltsGroupPositions();
        if (sameGroupCount >= groupCap) {
            String code = targetIsMajor ? "MAJORS_CORRELATION_GROUP_CAP" : "ALTS_CORRELATION_GROUP_CAP";
            incrementBlock(code);
            return CheckDecision.reject(code,
                    "group=" + (targetIsMajor ? "MAJORS" : "ALTS") + " count=" + sameGroupCount + " >= max=" + groupCap,
                    false);
        }

        return CheckDecision.allow();
    }

    private void incrementBlock(String reason) {
        if (meterRegistry != null) {
            Counter.builder("quant.risk.account_blocks")
                    .tag("reason", reason)
                    .register(meterRegistry)
                    .increment();
        }
    }

    private static boolean isOpen(String size) {
        if (size == null || size.isBlank()) return false;
        try {
            return new BigDecimal(size.trim()).signum() != 0;
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static BigDecimal estimateNotional(PositionSummary pos) {
        try {
            BigDecimal sz = new BigDecimal(pos.size().trim()).abs();
            BigDecimal px = pos.effectivePrice();
            return px == null ? BigDecimal.ZERO : sz.multiply(px);
        } catch (Exception ex) {
            return BigDecimal.ZERO;
        }
    }

    private static String normalizeDir(String dir) {
        if (dir == null) return "LONG";
        return ("SHORT".equalsIgnoreCase(dir) || "sell".equalsIgnoreCase(dir)) ? "SHORT" : "LONG";
    }
}
