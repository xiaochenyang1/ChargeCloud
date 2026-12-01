CREATE TABLE device_alarm_v29 (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    device_id BIGINT NOT NULL,
    gun_no VARCHAR(32) NOT NULL,
    kind VARCHAR(16) NOT NULL,
    source VARCHAR(24) NOT NULL,
    state VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    opened_ms BIGINT NOT NULL,
    recovered_ms BIGINT NULL,
    active_slot INT NULL DEFAULT 1,
    order_no CHAR(36) NULL,
    session_id CHAR(36) NULL,
    command_key VARCHAR(36) NOT NULL DEFAULT '',
    verification VARCHAR(16) NULL,
    FOREIGN KEY (device_id) REFERENCES charge_device(id),
    FOREIGN KEY (order_no) REFERENCES charge_order(order_no),
    CONSTRAINT uk_alarm_incident UNIQUE (device_id, active_slot, kind, gun_no, command_key),
    CONSTRAINT ck_alarm_kind CHECK (
        (order_no IS NULL AND session_id IS NULL AND command_key='' AND verification IS NULL
            AND ((kind='OFFLINE' AND gun_no='' AND source IN ('HEARTBEAT_TIMEOUT','DEVICE_REPORT'))
                OR (kind='GUN_FAULT' AND gun_no<>'' AND source='DEVICE_REPORT')))
        OR (order_no IS NOT NULL AND session_id IS NOT NULL AND command_key<>'' AND gun_no<>''
            AND verification IS NOT NULL AND (
                (kind IN ('START_TIMEOUT','STOP_TIMEOUT') AND source='COMMAND_TIMEOUT' AND (
                    (verification='PENDING' AND recovered_ms IS NULL)
                    OR (recovered_ms IS NOT NULL AND (verification='ENDED'
                        OR (kind='START_TIMEOUT' AND verification IN ('STARTED','REJECTED'))))))
                OR (kind IN ('START_REJECTED','CHARGE_FAULT') AND source='DEVICE_REPORT'
                    AND verification='CONFIRMED' AND recovered_ms IS NULL)))
    ),
    CONSTRAINT ck_alarm_workflow CHECK (state IN ('OPEN','PROCESSING','CLOSED')),
    CONSTRAINT ck_alarm_active CHECK ((active_slot IS NOT NULL AND active_slot=1 AND recovered_ms IS NULL)
        OR (active_slot IS NULL AND recovered_ms IS NOT NULL AND recovered_ms>=opened_ms))
);
CREATE INDEX idx_alarm_history_v29 ON device_alarm_v29 (device_id, id);

CREATE TABLE device_alarm_record_v29 (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    alarm_id BIGINT NOT NULL,
    admin_id BIGINT NOT NULL,
    action VARCHAR(12) NOT NULL,
    note VARCHAR(500) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    FOREIGN KEY (alarm_id) REFERENCES device_alarm_v29(id),
    FOREIGN KEY (admin_id) REFERENCES sys_admin(id),
    UNIQUE (alarm_id, action),
    CONSTRAINT ck_alarm_action CHECK (action IN ('PROCESS','CLOSE'))
);

INSERT INTO device_alarm_v29 (id,device_id,gun_no,kind,source,state,opened_ms,recovered_ms,active_slot)
SELECT id,device_id,gun_no,kind,source,state,opened_ms,recovered_ms,active_slot FROM device_alarm;
INSERT INTO device_alarm_record_v29 (id,alarm_id,admin_id,action,note,recorded_ms)
SELECT id,alarm_id,admin_id,action,note,recorded_ms FROM device_alarm_record;

DROP TABLE device_alarm_record;
DROP TABLE device_alarm;
ALTER TABLE device_alarm_v29 RENAME TO device_alarm;
ALTER TABLE device_alarm_record_v29 RENAME TO device_alarm_record;
