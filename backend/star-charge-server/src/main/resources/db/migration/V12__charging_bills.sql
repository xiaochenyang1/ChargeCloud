ALTER TABLE charge_order ADD COLUMN billing_issue VARCHAR(200);
ALTER TABLE charge_order ADD COLUMN review_at BIGINT;
ALTER TABLE charge_order ADD COLUMN review_kind VARCHAR(12);
CREATE INDEX idx_order_settlement ON charge_order(state,billing_issue,id);
CREATE INDEX idx_station_orders ON charge_order(station_id,id);

CREATE TABLE charge_bill (
    order_no CHAR(36) PRIMARY KEY,
    bill_no CHAR(36) NOT NULL UNIQUE,
    created_ms BIGINT NOT NULL,
    energy_kwh DECIMAL(16,3) NOT NULL,
    electricity_fee DECIMAL(24,2) NOT NULL,
    service_fee DECIMAL(24,2) NOT NULL,
    parking_fee DECIMAL(24,2) NOT NULL,
    discount_amount DECIMAL(24,2) NOT NULL,
    payable DECIMAL(24,2) NOT NULL,
    FOREIGN KEY (order_no) REFERENCES charge_order(order_no),
    CHECK (payable >= 0 AND payable = electricity_fee + service_fee + parking_fee - discount_amount)
);
CREATE TABLE charge_order_detail (
    order_no CHAR(36) NOT NULL,
    from_ms BIGINT NOT NULL, until_ms BIGINT NOT NULL,
    band VARCHAR(8) NOT NULL,
    start_kwh DECIMAL(16,3) NOT NULL, end_kwh DECIMAL(16,3) NOT NULL,
    electricity_rate DECIMAL(8,4) NOT NULL, service_rate DECIMAL(8,4) NOT NULL,
    electricity_amount DECIMAL(26,7) NOT NULL, service_amount DECIMAL(26,7) NOT NULL,
    PRIMARY KEY (order_no,from_ms),
    FOREIGN KEY (order_no) REFERENCES charge_bill(order_no),
    CHECK (until_ms >= from_ms AND end_kwh >= start_kwh)
);
CREATE TABLE charge_bill_evidence (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    order_no CHAR(36) NOT NULL,
    kind VARCHAR(12) NOT NULL, reading_ms BIGINT NOT NULL,
    meter_kwh DECIMAL(16,3), source_note VARCHAR(300) NOT NULL,
    admin_id BIGINT NOT NULL, created_ms BIGINT NOT NULL,
    FOREIGN KEY (order_no) REFERENCES charge_order(order_no),
    FOREIGN KEY (admin_id) REFERENCES sys_admin(id)
);
CREATE INDEX idx_bill_evidence ON charge_bill_evidence(order_no,id);

CREATE TABLE charge_bill_meter_query (
    query_id CHAR(36) PRIMARY KEY,
    order_no CHAR(36) NOT NULL,
    kind VARCHAR(12) NOT NULL, reading_ms BIGINT NOT NULL,
    last_sent_ms BIGINT NOT NULL DEFAULT 0,
    result VARCHAR(12) NOT NULL DEFAULT 'PENDING', meter_kwh DECIMAL(16,3),
    received_ms BIGINT,
    UNIQUE(order_no,kind,reading_ms),
    FOREIGN KEY(order_no) REFERENCES charge_order(order_no)
);
