ALTER TABLE charge_device ADD COLUMN heartbeat_key VARBINARY(32) NULL;
ALTER TABLE charge_device ADD COLUMN last_report_ms BIGINT NULL;
ALTER TABLE charge_device ADD COLUMN last_heartbeat_at TIMESTAMP(3) NULL;
ALTER TABLE charge_device ADD COLUMN heartbeat_until TIMESTAMP(3) NULL;
CREATE INDEX idx_device_heartbeat_expiry ON charge_device (connection_status, heartbeat_until);
