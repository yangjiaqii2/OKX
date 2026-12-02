package com.example.quant.realtime.exit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "position_time_stop")
public class PositionTimeStopEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false, length = 64, unique = true)
    private String orderId;

    @Column(name = "user_name", nullable = false, length = 128)
    private String userName;

    @Column(name = "agent_id")
    private Long agentId;

    @Column(name = "symbol", nullable = false, length = 64)
    private String symbol;

    @Column(name = "pos_side", nullable = false, length = 16)
    private String posSide;

    @Column(name = "expire_at", nullable = false)
    private Instant expireAt;

    @Column(name = "status", nullable = false, length = 32)
    private String status = "ARMED";

    @Column(name = "close_cl_ord_id", length = 64)
    private String closeClOrdId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() { return id; }
    public String getOrderId() { return orderId; }
    public void setOrderId(String orderId) { this.orderId = orderId; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public String getPosSide() { return posSide; }
    public void setPosSide(String posSide) { this.posSide = posSide; }
    public Instant getExpireAt() { return expireAt; }
    public void setExpireAt(Instant expireAt) { this.expireAt = expireAt; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getCloseClOrdId() { return closeClOrdId; }
    public void setCloseClOrdId(String closeClOrdId) { this.closeClOrdId = closeClOrdId; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
