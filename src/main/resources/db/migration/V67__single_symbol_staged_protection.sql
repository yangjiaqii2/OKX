ALTER TABLE single_symbol_trade_record ADD COLUMN initial_risk DECIMAL(20,8);
ALTER TABLE single_symbol_trade_record ADD COLUMN tp2_price DECIMAL(20,8);
ALTER TABLE single_symbol_trade_record ADD COLUMN protection_stage INT NOT NULL DEFAULT 0;
ALTER TABLE single_symbol_trade_record ADD COLUMN entry_client_id VARCHAR(32);
ALTER TABLE single_symbol_trade_record ADD COLUMN confirmed_stop_price DECIMAL(20,8);
ALTER TABLE single_symbol_trade_record ADD COLUMN protection_status VARCHAR(40);
ALTER TABLE single_symbol_trade_record ADD COLUMN attached_algo_id VARCHAR(64);
ALTER TABLE single_symbol_trade_record ADD COLUMN attachment_terminal BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE single_symbol_protection_leg (
    client_id VARCHAR(32) PRIMARY KEY,
    trade_id BIGINT NOT NULL,
    role_code VARCHAR(1) NOT NULL,
    generation INT NOT NULL,
    confirmed_fill DECIMAL(20,8) NOT NULL,
    market BOOLEAN NOT NULL,
    terminal BOOLEAN NOT NULL,
    UNIQUE (trade_id, role_code, generation)
);
