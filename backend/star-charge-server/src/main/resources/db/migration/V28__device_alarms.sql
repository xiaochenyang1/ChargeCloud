CREATE TABLE device_alarm (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_id BIGINT NOT NULL,
    gun_no VARCHAR(32) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    source VARCHAR(24) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    opened_ms BIGINT NOT NULL,
    recovered_ms BIGINT NULL,
    active_slot INT NULL DEFAULT 1,
    FOREIGN KEY (device_id) REFERENCES charge_device(id),
    CONSTRAINT uk_alarm_active UNIQUE (device_id, active_slot, kind, gun_no),
    CHECK ((kind='OFFLINE' AND gun_no='' AND source IN ('HEARTBEAT_TIMEOUT','DEVICE_REPORT'))
        OR (kind='GUN_FAULT' AND gun_no<>'' AND source='DEVICE_REPORT')),
    CHECK (state IN ('OPEN','PROCESSING','CLOSED')),
    CHECK ((active_slot IS NOT NULL AND active_slot=1 AND recovered_ms IS NULL)
        OR (active_slot IS NULL AND recovered_ms IS NOT NULL AND recovered_ms>=opened_ms))
);
CREATE INDEX idx_alarm_device_history ON device_alarm (device_id, id);

CREATE TABLE device_alarm_record (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    alarm_id BIGINT NOT NULL,
    admin_id BIGINT NOT NULL,
    action VARCHAR(12) NOT NULL,
    note VARCHAR(500) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    FOREIGN KEY (alarm_id) REFERENCES device_alarm(id),
    FOREIGN KEY (admin_id) REFERENCES sys_admin(id),
    UNIQUE (alarm_id, action),
    CHECK (action IN ('PROCESS','CLOSE'))
);
