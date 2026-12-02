-- V65: Single-symbol agent open/close trade ledger (powers Agent trade records modal & lifecycle view)
CREATE TABLE IF NOT EXISTS single_symbol_trade_record (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    agent_id BIGINT NOT NULL,
    user_name VARCHAR(128) NOT NULL,
    symbol VARCHAR(64) NOT NULL,
    direction VARCHAR(16) NOT NULL,
    order_id VARCHAR(64) NULL,
    margin_usdt DECIMAL(18, 4) NOT NULL,
    leverage INT NOT NULL,
    contract_size DECIMAL(20, 8) NOT NULL,
    entry_price DECIMAL(20, 8) NOT NULL,
    tp_price DECIMAL(20, 8) NULL,
    sl_price DECIMAL(20, 8) NULL,
    exit_price DECIMAL(20, 8) NULL,
    realized_pnl_usdt DECIMAL(18, 4) NULL,
    status VARCHAR(32) NOT NULL,
    ai_model VARCHAR(64) NULL,
    analysis_reason VARCHAR(512) NULL,
    opened_at TIMESTAMP NOT NULL,
    closed_at TIMESTAMP NULL
);

CREATE INDEX idx_ss_trade_agent_opened ON single_symbol_trade_record (agent_id, opened_at);
CREATE INDEX idx_ss_trade_user_status ON single_symbol_trade_record (user_name, status);
