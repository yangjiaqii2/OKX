CREATE TABLE IF NOT EXISTS position_time_stop (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_id VARCHAR(64) NOT NULL,
    user_name VARCHAR(128) NOT NULL,
    agent_id BIGINT NULL,
    symbol VARCHAR(64) NOT NULL,
    pos_side VARCHAR(16) NOT NULL,
    expire_at TIMESTAMP NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'ARMED',
    close_cl_ord_id VARCHAR(64) NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE UNIQUE INDEX uk_position_time_stop_order ON position_time_stop (order_id);
CREATE INDEX idx_position_time_stop_status_expire ON position_time_stop (status, expire_at);
