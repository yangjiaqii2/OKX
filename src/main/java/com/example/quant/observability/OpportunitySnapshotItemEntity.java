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
@Table(name = "opportunity_snapshot_item")
public class OpportunitySnapshotItemEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "snapshot_id", nullable = false)
    private Long snapshotId;

    @Column(name = "scan_id", nullable = false, length = 64)
    private String scanId;

    @Column(name = "inst_id", nullable = false, length = 64)
    private String instId;

    @Column(name = "rank_no", nullable = false)
    private int rankNo;

    @Column(name = "published", nullable = false)
    private boolean published;

    @Column(name = "v1_score", nullable = false)
    private int v1Score;

    @Column(name = "final_rank_score", precision = 10, scale = 4)
    private BigDecimal finalRankScore;

    @Column(name = "v2_ranking_score", precision = 10, scale = 4)
    private BigDecimal v2RankingScore;

    @Column(name = "v2_normalized_score", precision = 10, scale = 4)
    private BigDecimal v2NormalizedScore;

    @Column(name = "v2_coverage_ratio", precision = 8, scale = 4)
    private BigDecimal v2CoverageRatio;

    @Column(name = "last_price", precision = 30, scale = 12)
    private BigDecimal lastPrice;

    @Column(name = "volume_24h", precision = 30, scale = 6)
    private BigDecimal volume24h;

    @Column(name = "spread_bps", precision = 12, scale = 4)
    private BigDecimal spreadBps;

    @Column(name = "direction", length = 16)
    private String direction;

    @Column(name = "signal_type", length = 32)
    private String signalType;

    @Column(name = "scan_action", length = 32)
    private String scanAction;

    @Column(name = "deny_reason", length = 512)
    private String denyReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public Long getSnapshotId() { return snapshotId; }
    public void setSnapshotId(Long snapshotId) { this.snapshotId = snapshotId; }
    public String getScanId() { return scanId; }
    public void setScanId(String scanId) { this.scanId = scanId; }
    public String getInstId() { return instId; }
    public void setInstId(String instId) { this.instId = instId; }
    public int getRankNo() { return rankNo; }
    public void setRankNo(int rankNo) { this.rankNo = rankNo; }
    public boolean isPublished() { return published; }
    public void setPublished(boolean published) { this.published = published; }
    public int getV1Score() { return v1Score; }
    public void setV1Score(int v1Score) { this.v1Score = v1Score; }
    public BigDecimal getFinalRankScore() { return finalRankScore; }
    public void setFinalRankScore(BigDecimal finalRankScore) { this.finalRankScore = finalRankScore; }
    public BigDecimal getV2RankingScore() { return v2RankingScore; }
    public void setV2RankingScore(BigDecimal v2RankingScore) { this.v2RankingScore = v2RankingScore; }
    public BigDecimal getV2NormalizedScore() { return v2NormalizedScore; }
    public void setV2NormalizedScore(BigDecimal v2NormalizedScore) { this.v2NormalizedScore = v2NormalizedScore; }
    public BigDecimal getV2CoverageRatio() { return v2CoverageRatio; }
    public void setV2CoverageRatio(BigDecimal v2CoverageRatio) { this.v2CoverageRatio = v2CoverageRatio; }
    public BigDecimal getLastPrice() { return lastPrice; }
    public void setLastPrice(BigDecimal lastPrice) { this.lastPrice = lastPrice; }
    public BigDecimal getVolume24h() { return volume24h; }
    public void setVolume24h(BigDecimal volume24h) { this.volume24h = volume24h; }
    public BigDecimal getSpreadBps() { return spreadBps; }
    public void setSpreadBps(BigDecimal spreadBps) { this.spreadBps = spreadBps; }
    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }
    public String getSignalType() { return signalType; }
    public void setSignalType(String signalType) { this.signalType = signalType; }
    public String getScanAction() { return scanAction; }
    public void setScanAction(String scanAction) { this.scanAction = scanAction; }
    public String getDenyReason() { return denyReason; }
    public void setDenyReason(String denyReason) { this.denyReason = denyReason; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
