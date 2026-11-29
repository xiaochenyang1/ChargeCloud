ALTER TABLE charge_order ADD CONSTRAINT uk_order_tenant_number UNIQUE (tenant_id,order_no);

CREATE TABLE payment_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    payment_no CHAR(32) NOT NULL UNIQUE,
    order_no CHAR(36) NOT NULL,
    tenant_id BIGINT NOT NULL,
    active_order CHAR(36) UNIQUE,
    app_id VARCHAR(32) NOT NULL,
    seller_id VARCHAR(32) NOT NULL,
    amount DECIMAL(24,2) NOT NULL,
    state VARCHAR(12) NOT NULL,
    created_ms BIGINT NOT NULL,
    expires_ms BIGINT NOT NULL,
    next_check_ms BIGINT NOT NULL,
    UNIQUE (tenant_id,order_no,payment_no),
    FOREIGN KEY (tenant_id,order_no) REFERENCES charge_order(tenant_id,order_no),
    FOREIGN KEY (order_no) REFERENCES charge_bill(order_no),
    CHECK (amount > 0),
    CHECK ((state='PENDING' AND active_order IS NOT NULL AND active_order=order_no)
        OR (state IN ('PAID','CLOSED') AND active_order IS NULL))
);
CREATE INDEX idx_payment_order_history ON payment_order(order_no,id);
CREATE INDEX idx_payment_check ON payment_order(state,next_check_ms);

CREATE TABLE payment_record (
    payment_no CHAR(32) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    order_no CHAR(36) NOT NULL UNIQUE,
    trade_no VARCHAR(64) NOT NULL UNIQUE,
    amount DECIMAL(24,2) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    FOREIGN KEY (tenant_id,order_no,payment_no) REFERENCES payment_order(tenant_id,order_no,payment_no),
    CHECK (amount > 0)
);
CREATE INDEX idx_payment_record_tenant_time ON payment_record(tenant_id,recorded_ms);
