CREATE TABLE charge_owner_coupon (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    coupon_no CHAR(36) NOT NULL UNIQUE,
    station_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    source_order CHAR(36) NOT NULL,
    issued_by BIGINT NOT NULL,
    request_id CHAR(36) NOT NULL,
    name VARCHAR(64) NOT NULL,
    amount DECIMAL(10,2) NOT NULL,
    minimum_amount DECIMAL(10,2) NOT NULL,
    issued_ms BIGINT NOT NULL,
    expires_ms BIGINT NOT NULL,
    used_order CHAR(36) UNIQUE,
    used_ms BIGINT,
    UNIQUE(station_id,issued_by,request_id),
    FOREIGN KEY(station_id) REFERENCES charge_station(id),
    FOREIGN KEY(owner_id) REFERENCES charge_owner(id),
    FOREIGN KEY(source_order) REFERENCES charge_order(order_no),
    FOREIGN KEY(issued_by) REFERENCES sys_admin(id),
    FOREIGN KEY(used_order) REFERENCES charge_order(order_no),
    CHECK (amount>0 AND minimum_amount>=0 AND expires_ms>issued_ms),
    CHECK ((used_order IS NULL AND used_ms IS NULL) OR (used_order IS NOT NULL AND used_ms IS NOT NULL))
);
CREATE INDEX idx_coupon_owner ON charge_owner_coupon(owner_id,id);
CREATE INDEX idx_coupon_redemption ON charge_owner_coupon(owner_id,station_id,used_order,expires_ms);
