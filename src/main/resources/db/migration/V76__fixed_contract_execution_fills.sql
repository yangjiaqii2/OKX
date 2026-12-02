ALTER TABLE single_symbol_trade_record ADD COLUMN exchange_mode VARCHAR(16);
ALTER TABLE single_symbol_trade_record ADD COLUMN fill_audit_complete BOOLEAN NULL;
UPDATE single_symbol_trade_record SET fill_audit_complete = FALSE WHERE exit_policy_json IS NOT NULL;
ALTER TABLE single_symbol_trade_record ADD COLUMN fill_audit_after TIMESTAMP(3) NULL;
ALTER TABLE single_symbol_trade_record ADD COLUMN fill_audit_cursor BIGINT NOT NULL DEFAULT 0;
CREATE INDEX idx_ss_audit_due ON single_symbol_trade_record (fill_audit_complete, fill_audit_after, id);

CREATE TABLE single_symbol_execution_fill (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    trade_record_id BIGINT NOT NULL,
    level_code VARCHAR(16) NOT NULL,
    order_id VARCHAR(64) NOT NULL,
    exchange_trade_id VARCHAR(64) NOT NULL,
    side VARCHAR(4) NOT NULL,
    price DECIMAL(38,18) NOT NULL,
    size DECIMAL(38,18) NOT NULL,
    signed_fee DECIMAL(38,18) NOT NULL,
    fee_currency VARCHAR(32) NOT NULL,
    executed_at TIMESTAMP(3) NOT NULL,
    reference_price DECIMAL(38,18) NOT NULL,
    trigger_price DECIMAL(38,18),
    CONSTRAINT uq_ss_execution_fill UNIQUE (trade_record_id, order_id, exchange_trade_id)
);
