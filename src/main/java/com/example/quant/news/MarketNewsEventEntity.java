package com.example.quant.news;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;

/** Also supplies the schema for the local profile, which uses Hibernate update without Flyway. */
@Entity
@Table(name = "market_news_event", indexes = @Index(name = "idx_market_news_published", columnList = "published_at"))
class MarketNewsEventEntity {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, length = 32)
    private String source;
    @Column(name = "external_id", nullable = false, length = 64, unique = true)
    private String externalId;
    @Column(nullable = false, length = 512)
    private String title;
    @Column(nullable = false, length = 2048)
    private String url;
    @Column(name = "published_at", nullable = false)
    private Instant publishedAt;
    @Column(name = "fetched_at", nullable = false)
    private Instant fetchedAt;
    @Column(nullable = false, length = 16)
    private String sentiment;
    @Column(nullable = false)
    private int impact;
    @Column(nullable = false, length = 16)
    private String scope;
    @Column(name = "symbols_csv", nullable = false, length = 512)
    private String symbolsCsv;
    @Column(name = "decay_minutes", nullable = false)
    private int decayMinutes;
    @Column(nullable = false, length = 512)
    private String summary;
    @Column(name = "classified_at", nullable = false)
    private Instant classifiedAt;
}
