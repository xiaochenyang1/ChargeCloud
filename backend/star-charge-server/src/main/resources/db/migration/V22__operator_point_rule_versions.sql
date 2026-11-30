CREATE TABLE member_point_rule (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    version_no INT NOT NULL,
    request_id CHAR(36) NOT NULL,
    points_per_yuan INT NOT NULL,
    published_ms BIGINT NOT NULL,
    effective_ms BIGINT NOT NULL,
    UNIQUE (tenant_id, version_no),
    UNIQUE (tenant_id, request_id),
    FOREIGN KEY (tenant_id) REFERENCES operator_tenant(id),
    CHECK (version_no > 0 AND points_per_yuan BETWEEN 0 AND 100),
    CHECK (effective_ms >= published_ms)
);
CREATE INDEX idx_point_rule_effective ON member_point_rule(tenant_id, effective_ms, version_no);

ALTER TABLE member_point_entry ADD COLUMN rule_id BIGINT;
ALTER TABLE member_point_entry ADD CONSTRAINT fk_point_entry_rule FOREIGN KEY (rule_id) REFERENCES member_point_rule(id);
