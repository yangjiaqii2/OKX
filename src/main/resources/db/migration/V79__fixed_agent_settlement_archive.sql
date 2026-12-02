ALTER TABLE quant_trading_agent ADD COLUMN archived_at TIMESTAMP(6) NULL;
ALTER TABLE quant_trading_agent ADD COLUMN archived_exchange_mode VARCHAR(16) NULL;
CREATE INDEX idx_agent_archived ON quant_trading_agent (archived_at, active_position_side);
