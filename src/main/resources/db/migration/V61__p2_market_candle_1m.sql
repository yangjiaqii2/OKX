CREATE TABLE IF NOT EXISTS market_candle_1m (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    symbol VARCHAR(64) NOT NULL,
    open_time TIMESTAMP NOT NULL,
    open_price DECIMAL(30, 12) NOT NULL,
    high_price DECIMAL(30, 12) NOT NULL,
    low_price DECIMAL(30, 12) NOT NULL,
    close_price DECIMAL(30, 12) NOT NULL,
    volume DECIMAL(30, 12) NOT NULL,
    quote_volume DECIMAL(30, 6) NULL,
    confirmed BOOLEAN NOT NULL DEFAULT TRUE,
    source VARCHAR(32) NOT NULL DEFAULT 'REST',
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uk_candle_1m_symbol_open ON market_candle_1m (symbol, open_time);
CREATE INDEX idx_candle_1m_open_time ON market_candle_1m (open_time);
