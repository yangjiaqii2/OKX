package com.example.quant.config;

import java.math.BigDecimal;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * P4/P5 实时行情 WS 与信号时效配置（默认关闭）。
 */
@Validated
@ConfigurationProperties(prefix = "quant.realtime", ignoreUnknownFields = false)
public class RealtimeProperties {
    private Ws ws = new Ws();
    private int signalTtlSeconds = 5;
    private BigDecimal maxPriceDriftAtrMult = new BigDecimal("0.50");

    public Ws ws() { return ws; }
    public Ws getWs() { return ws; }
    public void setWs(Ws ws) { this.ws = ws == null ? new Ws() : ws; }

    public int signalTtlSeconds() { return signalTtlSeconds; }
    public int getSignalTtlSeconds() { return signalTtlSeconds; }
    public void setSignalTtlSeconds(int signalTtlSeconds) { this.signalTtlSeconds = Math.max(1, signalTtlSeconds); }

    public BigDecimal maxPriceDriftAtrMult() { return maxPriceDriftAtrMult; }
    public BigDecimal getMaxPriceDriftAtrMult() { return maxPriceDriftAtrMult; }
    public void setMaxPriceDriftAtrMult(BigDecimal maxPriceDriftAtrMult) {
        this.maxPriceDriftAtrMult = maxPriceDriftAtrMult == null ? new BigDecimal("0.50") : maxPriceDriftAtrMult;
    }

    public static class Ws {
        private boolean enabled = false;
        private String publicUrl = "wss://ws.okx.com/ws/v5/public";
        private String demoPublicUrl = "wss://wspap.okx.com/ws/v5/public";
        private String businessUrl = "wss://ws.okx.com/ws/v5/business";
        private String demoBusinessUrl = "wss://wspap.okx.com/ws/v5/business";
        private List<Long> reconnectBackoffMs = List.of(500L, 1000L, 2000L, 5000L);
        private int heartbeatIntervalSeconds = 15;
        private int heartbeatTimeoutSeconds = 30;

        public boolean enabled() { return enabled; }
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean enabled) { this.enabled = enabled; }
        public String publicUrl() { return publicUrl; }
        public String getPublicUrl() { return publicUrl; }
        public void setPublicUrl(String publicUrl) { this.publicUrl = publicUrl; }
        public String demoPublicUrl() { return demoPublicUrl; }
        public String getDemoPublicUrl() { return demoPublicUrl; }
        public void setDemoPublicUrl(String demoPublicUrl) { this.demoPublicUrl = demoPublicUrl; }
        public String businessUrl() { return businessUrl; }
        public String getBusinessUrl() { return businessUrl; }
        public void setBusinessUrl(String businessUrl) { this.businessUrl = businessUrl; }
        public String demoBusinessUrl() { return demoBusinessUrl; }
        public String getDemoBusinessUrl() { return demoBusinessUrl; }
        public void setDemoBusinessUrl(String demoBusinessUrl) { this.demoBusinessUrl = demoBusinessUrl; }
        public List<Long> reconnectBackoffMs() { return reconnectBackoffMs; }
        public List<Long> getReconnectBackoffMs() { return reconnectBackoffMs; }
        public void setReconnectBackoffMs(List<Long> reconnectBackoffMs) {
            if (reconnectBackoffMs != null && !reconnectBackoffMs.isEmpty()) {
                this.reconnectBackoffMs = List.copyOf(reconnectBackoffMs);
            }
        }
        public int heartbeatIntervalSeconds() { return heartbeatIntervalSeconds; }
        public int getHeartbeatIntervalSeconds() { return heartbeatIntervalSeconds; }
        public void setHeartbeatIntervalSeconds(int s) { this.heartbeatIntervalSeconds = Math.max(5, s); }
        public int heartbeatTimeoutSeconds() { return heartbeatTimeoutSeconds; }
        public int getHeartbeatTimeoutSeconds() { return heartbeatTimeoutSeconds; }
        public void setHeartbeatTimeoutSeconds(int s) { this.heartbeatTimeoutSeconds = Math.max(10, s); }
    }
}
