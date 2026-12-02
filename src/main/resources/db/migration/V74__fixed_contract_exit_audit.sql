-- NULL policy identifies entries (including pending entry intents) created before the three-target strategy.
ALTER TABLE single_symbol_trade_record ADD COLUMN exit_policy_json TEXT;
ALTER TABLE single_symbol_trade_record ADD COLUMN initial_stop_price DECIMAL(28,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN reference_entry_price DECIMAL(28,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN initial_notional_usdt DECIMAL(30,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN tp3_price DECIMAL(28,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN confirmed_stop_size DECIMAL(28,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN actual_entry_fee_usdt DECIMAL(30,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN theoretical_net_usdt DECIMAL(30,12);
ALTER TABLE single_symbol_trade_record ADD COLUMN funding_fee_usdt DECIMAL(30,12);
