ALTER TABLE quant_trading_agent ADD COLUMN mode VARCHAR(32) NOT NULL DEFAULT 'MULTI_SYMBOL';
ALTER TABLE quant_trading_agent ADD COLUMN symbol VARCHAR(64) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN active_symbol VARCHAR(64) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN bound_at TIMESTAMP NULL;
ALTER TABLE quant_trading_agent ADD COLUMN bind_expires_at TIMESTAMP NULL;
ALTER TABLE quant_trading_agent ADD COLUMN bind_source VARCHAR(32) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN bind_snapshot_id BIGINT NULL;
ALTER TABLE quant_trading_agent ADD COLUMN bind_snapshot_rank INT NULL;
ALTER TABLE quant_trading_agent ADD COLUMN tp_pct DECIMAL(8, 4) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN tp_atr_mult DECIMAL(8, 4) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN sl_pct DECIMAL(8, 4) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN sl_atr_mult DECIMAL(8, 4) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN max_hold_minutes INT NULL;
ALTER TABLE quant_trading_agent ADD COLUMN cooldown_seconds INT NOT NULL DEFAULT 60;
ALTER TABLE quant_trading_agent ADD COLUMN signal_ttl_seconds INT NOT NULL DEFAULT 5;
ALTER TABLE quant_trading_agent ADD COLUMN exit_only BOOLEAN NOT NULL DEFAULT FALSE;

-- 一币一 Agent 数据库唯一约束：仅在活跃单币模式下写入 active_symbol，非活跃或非单币模式置 NULL（MySQL/H2 唯一索引均允许多个 NULL）
CREATE UNIQUE INDEX uk_trading_agent_user_active_symbol ON quant_trading_agent (user_name, active_symbol);
CREATE INDEX idx_trading_agent_mode_status ON quant_trading_agent (mode, status);

CREATE TABLE IF NOT EXISTS agent_symbol_binding_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    user_name VARCHAR(128) NOT NULL,
    symbol VARCHAR(64) NOT NULL,
    action VARCHAR(32) NOT NULL,
    source VARCHAR(32) NULL,
    snapshot_id BIGINT NULL,
    reason VARCHAR(256) NULL,
    bind_expires_at TIMESTAMP NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_binding_log_agent_created ON agent_symbol_binding_log (agent_id, created_at);
CREATE INDEX idx_binding_log_user_symbol ON agent_symbol_binding_log (user_name, symbol);
