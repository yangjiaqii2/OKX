package com.example.quant.agent.platform;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "direction_signal_audit", indexes = {
        @Index(name = "idx_direction_audit_due", columnList = "sym_outcome,id"),
        @Index(name = "idx_direction_audit_agent_time", columnList = "agent_id,evaluated_at")
})
public class DirectionSignalAuditEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(name = "agent_id", nullable = false) private Long agentId;
    @Column(name = "symbol", length = 64, nullable = false) private String symbol;
    @Column(name = "candidate_direction", length = 16, nullable = false) private String candidateDirection;
    @Column(name = "final_direction", length = 16, nullable = false) private String finalDirection;
    @Column(name = "skip_reason", length = 512) private String skipReason;
    @Column(name = "setup_type", length = 64) private String setupType;
    @Column(name = "total_score", nullable = false, precision = 6, scale = 2) private BigDecimal totalScore;
    @Column(name = "news_score", nullable = false) private int newsScore;
    @Column(name = "structure_score", nullable = false) private int structureScore;
    @Column(name = "flow_score", nullable = false, precision = 6, scale = 2) private BigDecimal flowScore;
    @Column(name = "anchor_score", nullable = false) private int anchorScore;
    @Column(name = "regime_score", nullable = false) private int regimeScore;
    @Column(name = "ai_confidence", precision = 10, scale = 6) private BigDecimal aiConfidence;
    @Column(name = "news_state", length = 32) private String newsState;
    @Column(name = "entry_ref_price", precision = 30, scale = 12) private BigDecimal entryRefPrice;
    @Column(name = "sym_target_pct", nullable = false, precision = 10, scale = 6) private BigDecimal symTargetPct = new BigDecimal("0.0060");
    @Column(name = "eval_window_minutes", nullable = false) private int evalWindowMinutes = 30;
    @Column(name = "sym_outcome", length = 16, nullable = false) private String symOutcome = "PENDING";
    @Column(name = "mfe_pct", precision = 24, scale = 10) private BigDecimal mfePct;
    @Column(name = "mae_pct", precision = 24, scale = 10) private BigDecimal maePct;
    @Column(name = "evaluated_at", nullable = false) private Instant evaluatedAt;
    @Column(name = "settled_at") private Instant settledAt;

    protected DirectionSignalAuditEntity() {}

    DirectionSignalAuditEntity(DirectionSignalAuditService.Evaluation e) {
        agentId = e.agentId();
        symbol = e.symbol();
        candidateDirection = e.candidateDirection() == null ? "SKIP" : e.candidateDirection();
        finalDirection = e.finalDirection() == null ? "SKIP" : e.finalDirection();
        String reason = e.skipReason();
        skipReason = reason == null || reason.length() <= 512 ? reason : reason.substring(0, 512);
        setupType = e.setupType();
        totalScore = BigDecimal.valueOf(e.totalScore());
        newsScore = e.newsScore();
        structureScore = e.structureScore();
        flowScore = BigDecimal.valueOf(e.flowScore());
        anchorScore = e.anchorScore();
        regimeScore = e.regimeScore();
        aiConfidence = e.aiConfidence();
        newsState = e.newsState();
        entryRefPrice = e.entryRefPrice();
        evaluatedAt = e.evaluatedAt();
    }

    Long id() { return id; }
    String symbol() { return symbol; }
    String direction() { return "SKIP".equals(finalDirection) ? candidateDirection : finalDirection; }
    BigDecimal entryRefPrice() { return entryRefPrice; }
    BigDecimal target() { return symTargetPct; }
    int minutes() { return evalWindowMinutes; }
    Instant evaluatedAt() { return evaluatedAt; }
}
