CREATE TABLE charge_order (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_no CHAR(36) NOT NULL UNIQUE,
    owner_id BIGINT NOT NULL,
    client_request_id CHAR(36) NOT NULL,
    station_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    device_id BIGINT NOT NULL,
    gun_id BIGINT NOT NULL,
    active_gun_id BIGINT UNIQUE,
    station_name VARCHAR(128) NOT NULL,
    device_code VARCHAR(64) NOT NULL,
    gun_no VARCHAR(32) NOT NULL,
    qr_token CHAR(36) NOT NULL,
    price_version INT NOT NULL,
    band VARCHAR(8) NOT NULL,
    electricity_rate DECIMAL(8,4) NOT NULL,
    service_rate DECIMAL(8,4) NOT NULL,
    state VARCHAR(24) NOT NULL,
    prior_state VARCHAR(24),
    reason VARCHAR(160),
    created_ms BIGINT NOT NULL,
    started_ms BIGINT,
    start_meter_kwh DECIMAL(16,3),
    ended_ms BIGINT,
    end_meter_kwh DECIMAL(16,3),
    CONSTRAINT uk_order_owner_request UNIQUE (owner_id,client_request_id),
    CONSTRAINT fk_order_owner FOREIGN KEY (owner_id) REFERENCES charge_owner(id),
    CONSTRAINT fk_order_station FOREIGN KEY (tenant_id,station_id) REFERENCES charge_station(tenant_id,id),
    CONSTRAINT fk_order_device FOREIGN KEY (device_id) REFERENCES charge_device(id),
    CONSTRAINT fk_order_gun FOREIGN KEY (gun_id) REFERENCES charge_gun(id),
    CONSTRAINT ck_order_occupant CHECK (active_gun_id IS NULL OR active_gun_id=gun_id)
);
CREATE INDEX idx_order_owner_cursor ON charge_order(owner_id,id);
CREATE INDEX idx_order_device_state ON charge_order(device_id,state);

CREATE TABLE charge_order_price_period (
    order_no CHAR(36) NOT NULL,
    day_key VARCHAR(10) NOT NULL,
    start_time CHAR(5) NOT NULL,
    band VARCHAR(8) NOT NULL,
    electricity_rate DECIMAL(8,4) NOT NULL,
    service_rate DECIMAL(8,4) NOT NULL,
    PRIMARY KEY(order_no,day_key,start_time),
    FOREIGN KEY (order_no) REFERENCES charge_order(order_no)
);

CREATE TABLE charge_start_command (
    command_id CHAR(36) NOT NULL PRIMARY KEY,
    order_no CHAR(36) NOT NULL UNIQUE,
    session_id CHAR(36) NOT NULL UNIQUE,
    expires_ms BIGINT NOT NULL,
    last_dispatch_ms BIGINT NOT NULL DEFAULT 0,
    dispatch_count INT NOT NULL DEFAULT 0,
    acknowledged BOOLEAN NOT NULL DEFAULT FALSE,
    FOREIGN KEY (order_no) REFERENCES charge_order(order_no)
);

CREATE TABLE charge_start_receipt (
    command_id CHAR(36) NOT NULL,
    evidence_hash CHAR(64) NOT NULL,
    received_ms BIGINT NOT NULL,
    evidence TEXT NOT NULL,
    PRIMARY KEY (command_id,evidence_hash),
    FOREIGN KEY (command_id) REFERENCES charge_start_command(command_id)
);
