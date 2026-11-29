-- 运营商 → 站点 → 设备 → 充电枪。设备与站点的复合外键校验租户归属。
CREATE TABLE charge_device (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    station_id BIGINT NOT NULL,
    device_code VARCHAR(64) NOT NULL,
    name VARCHAR(128) NOT NULL,
    manufacturer VARCHAR(128),
    model VARCHAR(128),
    connection_status VARCHAR(16) NOT NULL DEFAULT 'OFFLINE',
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT uk_device_code UNIQUE (device_code),
    CONSTRAINT fk_device_station FOREIGN KEY (tenant_id, station_id) REFERENCES charge_station (tenant_id, id)
);
CREATE INDEX idx_device_station_cursor ON charge_device (station_id, id);

CREATE TABLE charge_gun (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    device_id BIGINT NOT NULL,
    gun_no VARCHAR(32) NOT NULL,
    connector_type VARCHAR(2) NOT NULL,
    max_power_kw DECIMAL(7,2) NOT NULL,
    gun_status VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    qr_token CHAR(36) NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_gun_device FOREIGN KEY (device_id) REFERENCES charge_device (id),
    CONSTRAINT uk_gun_device_number UNIQUE (device_id, gun_no),
    CONSTRAINT uk_gun_qr_token UNIQUE (qr_token),
    CONSTRAINT ck_gun_type CHECK (connector_type IN ('AC', 'DC')),
    CONSTRAINT ck_gun_power CHECK (max_power_kw > 0)
);
CREATE INDEX idx_gun_device_cursor ON charge_gun (device_id, id);
