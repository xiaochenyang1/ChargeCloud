CREATE TABLE sys_admin_request_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    http_method VARCHAR(8) NOT NULL,
    route_template VARCHAR(255) NOT NULL,
    http_status SMALLINT NOT NULL,
    duration_ms BIGINT NOT NULL,
    error_kind VARCHAR(24),
    create_time DATETIME NOT NULL,
    CHECK (http_status BETWEEN 100 AND 599 AND duration_ms >= 0)
);

CREATE INDEX idx_admin_request_tenant_time ON sys_admin_request_log (tenant_id, create_time);
CREATE INDEX idx_admin_request_expiry ON sys_admin_request_log (create_time, id);
