-- V66: Track per-trade fee and agent cumulative fee (USDT)
ALTER TABLE single_symbol_trade_record ADD COLUMN fee_usdt DECIMAL(18, 4) NOT NULL DEFAULT 0.0000;
ALTER TABLE quant_trading_agent ADD COLUMN cumulative_fee_usdt DECIMAL(18, 4) NOT NULL DEFAULT 0.0000;
