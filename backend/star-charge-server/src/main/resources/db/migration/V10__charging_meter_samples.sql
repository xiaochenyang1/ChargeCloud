CREATE TABLE charge_order_energy_record (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    order_no CHAR(36) NOT NULL,
    sampled_ms BIGINT NOT NULL,
    create_time DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    meter_kwh DECIMAL(16,3) NOT NULL,
    power_kw DECIMAL(9,3) NOT NULL,
    voltage_v DECIMAL(9,3) NOT NULL,
    current_a DECIMAL(9,3) NOT NULL,
    valid_reading BOOLEAN NOT NULL,
    electricity_subtotal DECIMAL(26,7),
    service_subtotal DECIMAL(26,7),
    price_issue VARCHAR(32),
    CONSTRAINT fk_meter_sample_order FOREIGN KEY (order_no) REFERENCES charge_order(order_no),
    CONSTRAINT uk_meter_sample_time UNIQUE(order_no,sampled_ms),
    CONSTRAINT ck_meter_values CHECK (meter_kwh>=0 AND power_kw>=0 AND voltage_v>=0 AND current_a>=0)
);
CREATE INDEX idx_meter_valid_time ON charge_order_energy_record(order_no,valid_reading,sampled_ms);
