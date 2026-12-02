ALTER TABLE quant_auth_user ADD COLUMN demo_ai_direction VARCHAR(8) NOT NULL DEFAULT 'FOLLOW';
ALTER TABLE single_symbol_trade_record ADD COLUMN ai_direction_mode VARCHAR(8);
ALTER TABLE single_symbol_trade_record ADD COLUMN ai_raw_direction VARCHAR(8);
ALTER TABLE single_symbol_trade_record ADD COLUMN signal_source VARCHAR(8);
