CREATE TABLE direction_signal_audit (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    symbol VARCHAR(64) NOT NULL,
    candidate_direction VARCHAR(16) NOT NULL,
    final_direction VARCHAR(16) NOT NULL,
    skip_reason VARCHAR(512),
    setup_type VARCHAR(64),
    total_score DECIMAL(6,2) NOT NULL,
    news_score INT NOT NULL,
    structure_score INT NOT NULL,
    flow_score DECIMAL(6,2) NOT NULL,
    anchor_score INT NOT NULL,
    regime_score INT NOT NULL,
    ai_confidence DECIMAL(10,6),
    news_state VARCHAR(32),
    entry_ref_price DECIMAL(30,12),
    sym_target_pct DECIMAL(10,6) NOT NULL DEFAULT 0.0060,
    eval_window_minutes INT NOT NULL DEFAULT 30,
    sym_outcome VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    mfe_pct DECIMAL(24,10),
    mae_pct DECIMAL(24,10),
    evaluated_at TIMESTAMP(6) NOT NULL,
    settled_at TIMESTAMP(6) NULL
);
CREATE INDEX idx_direction_audit_due ON direction_signal_audit (sym_outcome, id);
CREATE INDEX idx_direction_audit_agent_time ON direction_signal_audit (agent_id, evaluated_at);

CREATE TABLE market_news_event (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    source VARCHAR(32) NOT NULL,
    external_id VARCHAR(64) NOT NULL UNIQUE,
    title VARCHAR(512) NOT NULL,
    url VARCHAR(2048) NOT NULL,
    published_at TIMESTAMP(6) NOT NULL,
    fetched_at TIMESTAMP(6) NOT NULL,
    sentiment VARCHAR(16) NOT NULL,
    impact INT NOT NULL,
    scope VARCHAR(16) NOT NULL,
    symbols_csv VARCHAR(512) NOT NULL,
    decay_minutes INT NOT NULL,
    summary VARCHAR(512) NOT NULL,
    classified_at TIMESTAMP(6) NOT NULL
);
CREATE INDEX idx_market_news_published ON market_news_event (published_at);
