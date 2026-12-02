package com.example.quant.observability;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "opportunity_snapshot")
public class OpportunitySnapshotEntity {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "scan_id", nullable = false, length = 64)
    private String scanId;

    @Column(name = "market_risk", length = 32)
    private String marketRisk;

    @Column(name = "total_scored", nullable = false)
    private int totalScored;

    @Column(name = "published_count", nullable = false)
    private int publishedCount;

    @Column(name = "captured_count", nullable = false)
    private int capturedCount;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public Long getId() { return id; }
    public String getScanId() { return scanId; }
    public void setScanId(String scanId) { this.scanId = scanId; }
    public String getMarketRisk() { return marketRisk; }
    public void setMarketRisk(String marketRisk) { this.marketRisk = marketRisk; }
    public int getTotalScored() { return totalScored; }
    public void setTotalScored(int totalScored) { this.totalScored = totalScored; }
    public int getPublishedCount() { return publishedCount; }
    public void setPublishedCount(int publishedCount) { this.publishedCount = publishedCount; }
    public int getCapturedCount() { return capturedCount; }
    public void setCapturedCount(int capturedCount) { this.capturedCount = capturedCount; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
