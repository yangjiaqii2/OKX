package com.example.quant.agent.platform;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "agent_symbol_binding_log")
public class AgentSymbolBindingLogEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "agent_id", nullable = false)
    private Long agentId;

    @Column(name = "user_name", nullable = false, length = 128)
    private String userName;

    @Column(name = "symbol", nullable = false, length = 64)
    private String symbol;

    @Column(name = "action", nullable = false, length = 32)
    private String action;

    @Column(name = "source", length = 32)
    private String source;

    @Column(name = "snapshot_id")
    private Long snapshotId;

    @Column(name = "reason", length = 256)
    private String reason;

    @Column(name = "bind_expires_at")
    private Instant bindExpiresAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public Long getAgentId() { return agentId; }
    public void setAgentId(Long agentId) { this.agentId = agentId; }
    public String getUserName() { return userName; }
    public void setUserName(String userName) { this.userName = userName; }
    public String getSymbol() { return symbol; }
    public void setSymbol(String symbol) { this.symbol = symbol; }
    public String getAction() { return action; }
    public void setAction(String action) { this.action = action; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public Long getSnapshotId() { return snapshotId; }
    public void setSnapshotId(Long snapshotId) { this.snapshotId = snapshotId; }
    public String getReason() { return reason; }
    public void setReason(String reason) { this.reason = reason; }
    public Instant getBindExpiresAt() { return bindExpiresAt; }
    public void setBindExpiresAt(Instant bindExpiresAt) { this.bindExpiresAt = bindExpiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
