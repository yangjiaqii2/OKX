ALTER TABLE quant_agent_memory ADD COLUMN source VARCHAR(32) NOT NULL DEFAULT 'MANUAL';
ALTER TABLE quant_agent_memory ADD COLUMN trade_mode VARCHAR(16) NULL;
ALTER TABLE quant_agent_memory ADD COLUMN source_trade_id BIGINT NULL;
CREATE INDEX idx_agent_memory_source_trade ON quant_agent_memory (agent_id, source_trade_id);
