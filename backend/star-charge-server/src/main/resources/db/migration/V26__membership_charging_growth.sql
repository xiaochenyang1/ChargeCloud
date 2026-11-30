CREATE TABLE member_growth_rule (
    tenant_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    request_id CHAR(36) NOT NULL,
    growth_per_yuan INT NOT NULL,
    published_ms BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, version_no),
    UNIQUE (tenant_id, request_id),
    FOREIGN KEY (tenant_id) REFERENCES operator_tenant(id),
    CHECK (version_no > 0 AND growth_per_yuan BETWEEN 0 AND 100)
);

ALTER TABLE refund_record ADD CONSTRAINT uk_growth_refund_source UNIQUE (tenant_id, payment_no, refund_no);

CREATE TABLE member_growth_entry (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    order_no CHAR(36) NOT NULL,
    payment_no CHAR(32) NOT NULL,
    earn_payment_no CHAR(32) UNIQUE,
    refund_no CHAR(32) UNIQUE,
    rule_version INT NOT NULL,
    growth_delta DECIMAL(24,0) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    FOREIGN KEY (tenant_id, rule_version) REFERENCES member_growth_rule(tenant_id, version_no),
    FOREIGN KEY (tenant_id, order_no, payment_no) REFERENCES payment_record(tenant_id, order_no, payment_no),
    FOREIGN KEY (tenant_id, payment_no, refund_no) REFERENCES refund_record(tenant_id, payment_no, refund_no),
    CHECK ((earn_payment_no IS NOT NULL AND earn_payment_no = payment_no AND refund_no IS NULL AND growth_delta > 0)
        OR (earn_payment_no IS NULL AND refund_no IS NOT NULL AND growth_delta < 0))
);
CREATE INDEX idx_growth_order_entry ON member_growth_entry(order_no, id);
