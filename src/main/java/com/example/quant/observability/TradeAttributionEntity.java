package com.example.quant.observability;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "trade_attribution")
public class TradeAttributionEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, length = 64, unique = true)
    private String orderId;

    @Column(name = "scan_id", length = 64)
    private String scanId;

    @Column(name = "user_name", nullable = false, length = 128)
    private String userName;

    @Column(name = "agent_id")
    private Long agentId;

    @Column(name = "symbol", nullable = false, length = 64)
    private String symbol;

    @Column(name = "direction", length = 16)
    private String direction;

    @Column(name = "rule_id", length = 64)
    private String ruleId;

    @Column(name = "rule_version", length = 32)
    private String ruleVersion;

    @Column(name = "signal_time")
    private Instant signalTime;

    @Column(name = "signal_price", precision = 30, scale = 12)
    private BigDecimal signalPrice;

    @Column(name = "order_sent_time")
    private Instant orderSentTime;

    @Column(name = "ack_time")
    private Instant ackTime;

    @Column(name = "fill_time")
    private Instant fillTime;

    @Column(name = "fill_price", precision = 30, scale = 12)
    private BigDecimal fillPrice;

    @Column(name = "slippage_bps", precision = 12, scale = 4)
    private BigDecimal slippageBps;

    @Column(name = "fee", precision = 30, scale = 12)
    private BigDecimal fee;

    @Column(name = "exit_reason", length = 64)
    private String exitReason;

    @Column(name = "mfe", precision = 12, scale = 4)
    private BigDecimal mfe;

    @Column(name = "mae", precision = 12, scale = 4)
    private BigDecimal mae;

    @Column(name = "hold_seconds")
    private Long holdSeconds;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() { return id; }
    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public String getScanId() { return scanId; }
    public void setScanId(String scanId) { this.scanId = scanId; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }
    public String getRuleId() { return ruleId; }
    public void setRuleId(String ruleId) { this.ruleId = ruleId; }
    public String getRuleVersion() { return ruleVersion; }
    public void setRuleVersion(String ruleVersion) { this.ruleVersion = ruleVersion; }
    public Instant getSignalTime() { return signalTime; }
    public void setSignalTime(Instant signalTime) { this.signalTime = signalTime; }
    public BigDecimal getSignalPrice() { return signalPrice; }
    public void setSignalPrice(BigDecimal signalPrice) { this.signalPrice = signalPrice; }
    public Instant getOrderSentTime() { return orderSentTime; }
    public void setOrderSentTime(Instant orderSentTime) { this.orderSentTime = orderSentTime; }
    public Instant getAckTime() { return ackTime; }
    public void setAckTime(Instant ackTime) { this.ackTime = ackTime; }
    public Instant getFillTime() { return fillTime; }
    public void setFillTime(Instant fillTime) { this.fillTime = fillTime; }
    public BigDecimal getFillPrice() { return fillPrice; }
    public void setFillPrice(BigDecimal fillPrice) { this.fillPrice = fillPrice; }
    public BigDecimal getSlippageBps() { return slippageBps; }
    public void setSlippageBps(BigDecimal slippageBps) { this.slippageBps = slippageBps; }
    public BigDecimal getFee() { return fee; }
    public void setFee(BigDecimal fee) { this.fee = fee; }
    public String getExitReason() { return exitReason; }
    public void setExitReason(String exitReason) { this.exitReason = exitReason; }
    public BigDecimal getMfe() { return mfe; }
    public void setMfe(BigDecimal mfe) { this.mfe = mfe; }
    public BigDecimal getMae() { return mae; }
    public void setMae(BigDecimal mae) { this.mae = mae; }
    public Long getHoldSeconds() { return holdSeconds; }
    public void setHoldSeconds(Long holdSeconds) { this.holdSeconds = holdSeconds; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
