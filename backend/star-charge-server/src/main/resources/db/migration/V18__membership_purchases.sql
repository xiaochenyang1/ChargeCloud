CREATE TABLE member_purchase (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    purchase_no CHAR(33) NOT NULL UNIQUE,
    owner_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    plan_id BIGINT NOT NULL,
    plan_revision INT NOT NULL,
    request_id CHAR(36) NOT NULL,
    plan_name VARCHAR(64) NOT NULL,
    price DECIMAL(10,2) NOT NULL,
    duration_days INT NOT NULL,
    benefits VARCHAR(1000) NOT NULL,
    state VARCHAR(12) NOT NULL DEFAULT 'CREATED',
    created_ms BIGINT NOT NULL,
    app_id VARCHAR(32),
    seller_id VARCHAR(32),
    checkout_until_ms BIGINT,
    next_check_ms BIGINT,
    trade_no VARCHAR(64) UNIQUE,
    recorded_ms BIGINT,
    channel_ms BIGINT,
    starts_ms BIGINT,
    ends_ms BIGINT,
    UNIQUE (owner_id,request_id),
    FOREIGN KEY (owner_id) REFERENCES charge_owner(id),
    FOREIGN KEY (tenant_id,plan_id) REFERENCES member_plan(tenant_id,id),
    CHECK (price > 0 AND duration_days > 0 AND plan_revision > 0),
    CHECK (state IN ('CREATED','PENDING','PAID','CLOSED')),
    CHECK ((state='PAID' AND trade_no IS NOT NULL AND recorded_ms IS NOT NULL AND starts_ms IS NOT NULL AND ends_ms IS NOT NULL AND ends_ms>starts_ms)
        OR (state<>'PAID' AND trade_no IS NULL AND starts_ms IS NULL AND ends_ms IS NULL))
);
CREATE INDEX idx_member_purchase_history ON member_purchase(owner_id,id);
CREATE INDEX idx_member_purchase_term ON member_purchase(owner_id,tenant_id,state,ends_ms);
CREATE INDEX idx_member_purchase_channel ON member_purchase(tenant_id,state,recorded_ms);
CREATE INDEX idx_member_purchase_check ON member_purchase(state,next_check_ms);
