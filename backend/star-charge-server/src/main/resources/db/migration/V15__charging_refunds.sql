ALTER TABLE payment_record ADD CONSTRAINT uk_paid_order_payment UNIQUE (tenant_id,order_no,payment_no);

CREATE TABLE refund_order (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    refund_no CHAR(32) NOT NULL UNIQUE,
    tenant_id BIGINT NOT NULL,
    order_no CHAR(36) NOT NULL,
    payment_no CHAR(32) NOT NULL,
    request_id CHAR(36) NOT NULL,
    amount DECIMAL(24,2) NOT NULL,
    reason VARCHAR(200) NOT NULL,
    state VARCHAR(16) NOT NULL,
    created_ms BIGINT NOT NULL,
    reviewed_by BIGINT,
    review_note VARCHAR(200),
    reviewed_ms BIGINT,
    attempts INT NOT NULL DEFAULT 0,
    next_check_ms BIGINT NOT NULL DEFAULT 0,
    lease_until_ms BIGINT NOT NULL DEFAULT 0,
    last_issue VARCHAR(160),
    UNIQUE (order_no,request_id),
    UNIQUE (tenant_id,payment_no,refund_no),
    FOREIGN KEY (tenant_id,order_no,payment_no) REFERENCES payment_record(tenant_id,order_no,payment_no),
    FOREIGN KEY (reviewed_by) REFERENCES sys_admin(id),
    CHECK (amount > 0),
    CHECK (state IN ('REQUESTED','PROCESSING','REFUNDED','REJECTED'))
);
CREATE INDEX idx_refund_tenant_state ON refund_order(tenant_id,state,id);
CREATE INDEX idx_refund_worker ON refund_order(state,next_check_ms,id);

CREATE TABLE refund_record (
    refund_no CHAR(32) PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    payment_no CHAR(32) NOT NULL,
    trade_no VARCHAR(64) NOT NULL,
    amount DECIMAL(24,2) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    FOREIGN KEY (tenant_id,payment_no,refund_no) REFERENCES refund_order(tenant_id,payment_no,refund_no),
    CHECK (amount > 0)
);
CREATE INDEX idx_refund_record_tenant_time ON refund_record(tenant_id,recorded_ms);
