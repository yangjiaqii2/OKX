package com.example.quant.config;

import java.math.BigDecimal;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * P7 账户级风控与全局急停配置。
 */
@Validated
@ConfigurationProperties(prefix = "quant.risk", ignoreUnknownFields = false)
public class AccountRiskProperties {
    public enum DailyLossAction {
        REJECT_NEW_ENTRIES,
        CLOSE_ONLY
    }

    private BigDecimal accountMaxGrossExposureUsdt = new BigDecimal("5000");
    private int maxSameDirectionPositions = 3;
    private int maxMajorsGroupPositions = 2;
    private int maxAltsGroupPositions = 2;
    private BigDecimal maxDailyLossPctWithUnrealized = new BigDecimal("3.0");
    private DailyLossAction dailyLossAction = DailyLossAction.REJECT_NEW_ENTRIES;
    private boolean killSwitch = false;

    public BigDecimal accountMaxGrossExposureUsdt() { return accountMaxGrossExposureUsdt; }
    public BigDecimal getAccountMaxGrossExposureUsdt() { return accountMaxGrossExposureUsdt; }
    public void setAccountMaxGrossExposureUsdt(BigDecimal val) { this.accountMaxGrossExposureUsdt = val; }

    public int maxSameDirectionPositions() { return maxSameDirectionPositions; }
    public int getMaxSameDirectionPositions() { return maxSameDirectionPositions; }
    public void setMaxSameDirectionPositions(int val) { this.maxSameDirectionPositions = Math.max(1, val); }

    public int maxMajorsGroupPositions() { return maxMajorsGroupPositions; }
    public int getMaxMajorsGroupPositions() { return maxMajorsGroupPositions; }
    public void setMaxMajorsGroupPositions(int val) { this.maxMajorsGroupPositions = Math.max(1, val); }

    public int maxAltsGroupPositions() { return maxAltsGroupPositions; }
    public int getMaxAltsGroupPositions() { return maxAltsGroupPositions; }
    public void setMaxAltsGroupPositions(int val) { this.maxAltsGroupPositions = Math.max(1, val); }

    public BigDecimal maxDailyLossPctWithUnrealized() { return maxDailyLossPctWithUnrealized; }
    public BigDecimal getMaxDailyLossPctWithUnrealized() { return maxDailyLossPctWithUnrealized; }
    public void setMaxDailyLossPctWithUnrealized(BigDecimal val) { this.maxDailyLossPctWithUnrealized = val; }

    public DailyLossAction dailyLossAction() { return dailyLossAction; }
    public DailyLossAction getDailyLossAction() { return dailyLossAction; }
    public void setDailyLossAction(DailyLossAction val) {
        this.dailyLossAction = val == null ? DailyLossAction.REJECT_NEW_ENTRIES : val;
    }

    public boolean killSwitch() { return killSwitch; }
    public boolean isKillSwitch() { return killSwitch; }
    public void setKillSwitch(boolean killSwitch) { this.killSwitch = killSwitch; }
}
