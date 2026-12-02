CREATE TABLE IF NOT EXISTS scan_funnel (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    scan_id VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL,
    universe_count INT NOT NULL DEFAULT 0,
    hard_filter_passed INT NOT NULL DEFAULT 0,
    scored_count INT NOT NULL DEFAULT 0,
    risk_passed_count INT NOT NULL DEFAULT 0,
    delivered_count INT NOT NULL DEFAULT 0,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    score_stats_json TEXT,
    factor_avg_json TEXT,
    reject_reason_counts_json TEXT,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uk_scan_funnel_scan_id ON scan_funnel (scan_id);
CREATE INDEX idx_scan_funnel_created ON scan_funnel (created_at);

CREATE TABLE IF NOT EXISTS opportunity_snapshot (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    scan_id VARCHAR(64) NOT NULL,
    market_risk VARCHAR(32),
    total_scored INT NOT NULL DEFAULT 0,
    published_count INT NOT NULL DEFAULT 0,
    captured_count INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_opp_snapshot_scan_id ON opportunity_snapshot (scan_id);
CREATE INDEX idx_opp_snapshot_created ON opportunity_snapshot (created_at);

CREATE TABLE IF NOT EXISTS opportunity_snapshot_item (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    snapshot_id BIGINT NOT NULL,
    scan_id VARCHAR(64) NOT NULL,
    inst_id VARCHAR(64) NOT NULL,
    rank_no INT NOT NULL,
    published BOOLEAN NOT NULL DEFAULT TRUE,
    v1_score INT NOT NULL DEFAULT 0,
    final_rank_score DECIMAL(10, 4),
    v2_ranking_score DECIMAL(10, 4),
    v2_normalized_score DECIMAL(10, 4),
    v2_coverage_ratio DECIMAL(8, 4),
    last_price DECIMAL(30, 12),
    volume_24h DECIMAL(30, 6),
    spread_bps DECIMAL(12, 4),
    direction VARCHAR(16),
    signal_type VARCHAR(32),
    scan_action VARCHAR(32),
    deny_reason VARCHAR(512),
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_opp_item_snapshot ON opportunity_snapshot_item (snapshot_id, rank_no);
CREATE INDEX idx_opp_item_symbol_created ON opportunity_snapshot_item (inst_id, created_at);

CREATE TABLE IF NOT EXISTS trade_attribution (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id VARCHAR(64) NOT NULL,
    scan_id VARCHAR(64),
    user_name VARCHAR(128) NOT NULL,
    agent_id BIGINT NULL,
    symbol VARCHAR(64) NOT NULL,
    direction VARCHAR(16),
    rule_id VARCHAR(64),
    rule_version VARCHAR(32),
    signal_time TIMESTAMP NULL,
    signal_price DECIMAL(30, 12),
    order_sent_time TIMESTAMP NULL,
    ack_time TIMESTAMP NULL,
    fill_time TIMESTAMP NULL,
    fill_price DECIMAL(30, 12),
    slippage_bps DECIMAL(12, 4),
    fee DECIMAL(30, 12),
    exit_reason VARCHAR(64),
    mfe DECIMAL(12, 4),
    mae DECIMAL(12, 4),
    hold_seconds BIGINT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uk_trade_attribution_order_id ON trade_attribution (order_id);
CREATE INDEX idx_trade_attr_symbol_created ON trade_attribution (symbol, created_at);
CREATE INDEX idx_trade_attr_agent_created ON trade_attribution (agent_id, created_at);
