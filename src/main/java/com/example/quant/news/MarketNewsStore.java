package com.example.quant.news;

import jakarta.annotation.PostConstruct;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
@DependsOnDatabaseInitialization
class MarketNewsStore {
    private static final Logger log = LoggerFactory.getLogger(MarketNewsStore.class);
    private final JdbcTemplate db;
    private final NamedParameterJdbcTemplate named;
    private volatile List<NewsDirectionGuard.Event> recent = List.of();

    MarketNewsStore(JdbcTemplate db) {
        this.db = db;
        this.named = new NamedParameterJdbcTemplate(db);
    }

    List<NewsDirectionGuard.Event> recent() { return recent; }

    @PostConstruct
    void load() {
        try {
            refresh(Instant.now());
        } catch (DataAccessException ex) {
            log.debug("Initial news snapshot unavailable ({})", ex.getClass().getSimpleName());
        }
    }

    void refresh(Instant now) {
        // Every classification enforces a 24h maximum lifetime. The same snapshot also serves the 2h status view.
        recent = List.copyOf(db.query("""
                SELECT source, title, url, published_at, sentiment, impact, scope, symbols_csv, decay_minutes, summary
                FROM market_news_event WHERE classified_at IS NOT NULL AND published_at >= ? AND published_at <= ?
                ORDER BY published_at DESC, id DESC
                """, (rs, row) -> new NewsDirectionGuard.Event(
                rs.getString("source"), rs.getString("title"), rs.getString("url"), rs.getTimestamp("published_at").toInstant(),
                rs.getString("sentiment"), rs.getInt("impact"), rs.getString("scope"),
                Arrays.stream(rs.getString("symbols_csv").split(",")).filter(s -> !s.isBlank()).toList(),
                rs.getInt("decay_minutes"), rs.getString("summary")),
                Timestamp.from(now.minus(NewsSentimentClassifier.MAX_DECAY_MINUTES, ChronoUnit.MINUTES)), Timestamp.from(now)));
    }

    Set<String> existingIds(List<NewsHeadline> headlines) {
        Set<String> existing = new HashSet<>();
        if (!headlines.isEmpty()) {
            List<String> ids = headlines.stream().map(NewsHeadline::externalId).distinct().toList();
            existing.addAll(named.queryForList("SELECT external_id FROM market_news_event WHERE external_id IN (:ids)",
                    Map.of("ids", ids), String.class));
        }
        return existing;
    }

    void insert(NewsHeadline h, NewsSentimentClassifier.Label c, Instant fetchedAt) {
        try {
            db.update("""
                    INSERT INTO market_news_event (source,external_id,title,url,published_at,fetched_at,
                        sentiment,impact,scope,symbols_csv,decay_minutes,summary,classified_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, h.source(), h.externalId(), h.title(), h.url(), Timestamp.from(h.publishedAt()),
                    Timestamp.from(fetchedAt), c.sentiment(), c.impact(), c.scope(), String.join(",", c.symbols()),
                    c.decayMinutes(), c.summary(), Timestamp.from(Instant.now()));
        } catch (DuplicateKeyException ignored) {
            // Another scheduler instance persisted this source event after the existence check.
        }
    }
}
