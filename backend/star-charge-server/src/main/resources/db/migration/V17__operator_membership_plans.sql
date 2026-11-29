CREATE TABLE member_plan (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    request_id CHAR(36) NOT NULL,
    name VARCHAR(64) NOT NULL,
    price DECIMAL(10,2) NOT NULL,
    duration_days INT NOT NULL,
    benefits VARCHAR(1000) NOT NULL,
    published BOOLEAN NOT NULL DEFAULT FALSE,
    revision INT NOT NULL DEFAULT 1,
    UNIQUE (tenant_id, request_id),
    UNIQUE (tenant_id, id),
    FOREIGN KEY (tenant_id) REFERENCES operator_tenant(id),
    CHECK (price > 0 AND duration_days > 0 AND revision > 0)
);
CREATE INDEX idx_member_plan_public ON member_plan (published, id);
CREATE INDEX idx_member_plan_tenant_public ON member_plan (tenant_id, published, id);
