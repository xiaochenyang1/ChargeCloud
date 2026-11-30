CREATE TABLE charge_coupon_campaign (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    station_id BIGINT NOT NULL,
    published_by BIGINT NOT NULL,
    request_id CHAR(36) NOT NULL,
    name VARCHAR(64) NOT NULL,
    amount DECIMAL(10,2) NOT NULL,
    minimum_amount DECIMAL(10,2) NOT NULL,
    valid_days INT NOT NULL,
    quantity INT NOT NULL,
    remaining INT NOT NULL,
    published_ms BIGINT NOT NULL,
    claim_until_ms BIGINT NOT NULL,
    closed BOOLEAN NOT NULL DEFAULT FALSE,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    UNIQUE (station_id, id),
    UNIQUE (station_id, published_by, request_id),
    FOREIGN KEY (tenant_id, station_id) REFERENCES charge_station (tenant_id, id),
    FOREIGN KEY (published_by) REFERENCES sys_admin (id),
    CHECK (amount > 0 AND minimum_amount >= 0 AND valid_days BETWEEN 1 AND 3650),
    CHECK (quantity BETWEEN 1 AND 100000 AND remaining BETWEEN 0 AND quantity),
    CHECK (claim_until_ms > published_ms)
);
CREATE INDEX idx_coupon_campaign_open ON charge_coupon_campaign (closed, id);

ALTER TABLE charge_owner_coupon MODIFY COLUMN source_order CHAR(36) NULL;
ALTER TABLE charge_owner_coupon MODIFY COLUMN issued_by BIGINT NULL;
ALTER TABLE charge_owner_coupon MODIFY COLUMN request_id CHAR(36) NULL;
ALTER TABLE charge_owner_coupon ADD COLUMN campaign_id BIGINT NULL;
ALTER TABLE charge_owner_coupon ADD CONSTRAINT uk_coupon_claim UNIQUE (campaign_id, owner_id);
ALTER TABLE charge_owner_coupon ADD CONSTRAINT fk_coupon_campaign_station
    FOREIGN KEY (station_id, campaign_id) REFERENCES charge_coupon_campaign (station_id, id);
ALTER TABLE charge_owner_coupon ADD CONSTRAINT ck_owner_coupon_source CHECK (
    (campaign_id IS NULL AND source_order IS NOT NULL AND issued_by IS NOT NULL AND request_id IS NOT NULL)
    OR (campaign_id IS NOT NULL AND source_order IS NULL AND issued_by IS NULL AND request_id IS NULL)
);
