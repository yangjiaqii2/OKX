package com.example.quant.observability;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "scan_funnel")
public class ScanFunnelEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "scan_id", nullable = false, length = 64, unique = true)
    private String scanId;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "universe_count", nullable = false)
    private int universeCount;

    @Column(name = "hard_filter_passed", nullable = false)
    private int hardFilterPassed;

    @Column(name = "scored_count", nullable = false)
    private int scoredCount;

    @Column(name = "risk_passed_count", nullable = false)
    private int riskPassedCount;

    @Column(name = "delivered_count", nullable = false)
    private int deliveredCount;

    @Column(name = "duration_ms", nullable = false)
    private long durationMs;

    @Column(name = "score_stats_json", columnDefinition = "TEXT")
    private String scoreStatsJson;

    @Column(name = "factor_avg_json", columnDefinition = "TEXT")
    private String factorAvgJson;

    @Column(name = "reject_reason_counts_json", columnDefinition = "TEXT")
    private String rejectReasonCountsJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public Long getId() { return id; }
    public String getScanId() { return scanId; }
    public void setScanId(String scanId) { this.scanId = scanId; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public int getUniverseCount() { return universeCount; }
    public void setUniverseCount(int universeCount) { this.universeCount = universeCount; }
    public int getHardFilterPassed() { return hardFilterPassed; }
    public void setHardFilterPassed(int hardFilterPassed) { this.hardFilterPassed = hardFilterPassed; }
    public int getScoredCount() { return scoredCount; }
    public void setScoredCount(int scoredCount) { this.scoredCount = scoredCount; }
    public int getRiskPassedCount() { return riskPassedCount; }
    public void setRiskPassedCount(int riskPassedCount) { this.riskPassedCount = riskPassedCount; }
    public int getDeliveredCount() { return deliveredCount; }
    public void setDeliveredCount(int deliveredCount) { this.deliveredCount = deliveredCount; }
    public long getDurationMs() { return durationMs; }
    public void setDurationMs(long durationMs) { this.durationMs = durationMs; }
    public String getScoreStatsJson() { return scoreStatsJson; }
    public void setScoreStatsJson(String scoreStatsJson) { this.scoreStatsJson = scoreStatsJson; }
    public String getFactorAvgJson() { return factorAvgJson; }
    public void setFactorAvgJson(String factorAvgJson) { this.factorAvgJson = factorAvgJson; }
    public String getRejectReasonCountsJson() { return rejectReasonCountsJson; }
    public void setRejectReasonCountsJson(String rejectReasonCountsJson) { this.rejectReasonCountsJson = rejectReasonCountsJson; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(Instant updatedAt) { this.updatedAt = updatedAt; }
}
