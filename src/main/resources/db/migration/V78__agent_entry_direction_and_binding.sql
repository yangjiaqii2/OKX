ALTER TABLE quant_trading_agent ADD COLUMN entry_direction VARCHAR(8) NOT NULL DEFAULT 'FOLLOW';

-- Retain existing agents' effective setting; newly created agents follow the AI.
UPDATE quant_trading_agent
SET entry_direction = 'REVERSE'
WHERE user_name IN (SELECT username FROM quant_auth_user WHERE demo_ai_direction = 'REVERSE');

-- A previously unbound agent cannot run. An explicit start will reacquire its configured contract.
UPDATE quant_trading_agent
SET status = 'PAUSED', next_trade_at = NULL, last_decision = 'BINDING_REQUIRED',
    last_summary = '合约绑定已失效，点击启动后重新绑定固定合约', revision = revision + 1
WHERE mode = 'SINGLE_SYMBOL' AND status = 'RUNNING' AND active_symbol IS NULL
  AND active_position_side IS NULL AND pending_entry_json IS NULL;
