-- V64: Single-symbol real-time continuous trading with fixed-margin equity tracking
ALTER TABLE quant_trading_agent ADD COLUMN cumulative_realized_pnl_usdt DECIMAL(18, 4) NOT NULL DEFAULT 0.0000;
ALTER TABLE quant_trading_agent ADD COLUMN started_at TIMESTAMP NULL;
ALTER TABLE quant_trading_agent ADD COLUMN next_trade_at TIMESTAMP NULL;
ALTER TABLE quant_trading_agent ADD COLUMN active_order_id VARCHAR(64) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN active_position_side VARCHAR(16) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN active_entry_price DECIMAL(20, 8) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN active_contract_size DECIMAL(20, 8) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN active_margin_usdt DECIMAL(18, 4) NULL;
