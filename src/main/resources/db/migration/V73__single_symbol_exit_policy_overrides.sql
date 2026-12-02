ALTER TABLE quant_trading_agent ADD COLUMN exit_policy_overrides TEXT NULL;

-- The old form automatically persisted 0.40 even when no override was supplied.
-- Keep the legacy columns for PAPER and pre-existing positions.
UPDATE quant_trading_agent
SET exit_policy_overrides = CONCAT('{"rPct":"', sl_pct, '"}')
WHERE mode = 'SINGLE_SYMBOL' AND sl_pct > 0 AND sl_pct <> 0.40;
