CREATE TABLE station_fault_ticket (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    station_id BIGINT NOT NULL,
    alarm_id BIGINT NOT NULL UNIQUE,
    assignee_id BIGINT NULL,
    state VARCHAR(24) NOT NULL,
    revision INT NOT NULL,
    created_ms BIGINT NOT NULL,
    updated_ms BIGINT NOT NULL,
    FOREIGN KEY (station_id) REFERENCES charge_station(id),
    FOREIGN KEY (alarm_id) REFERENCES device_alarm(id),
    FOREIGN KEY (assignee_id) REFERENCES sys_admin(id),
    CONSTRAINT ck_fault_ticket_state CHECK ((state='OPEN' AND assignee_id IS NULL)
        OR (state IN ('ASSIGNED','AWAITING_ACCEPTANCE','ACCEPTED') AND assignee_id IS NOT NULL)),
    CONSTRAINT ck_fault_ticket_revision CHECK (revision>=1 AND updated_ms>=created_ms)
);
CREATE INDEX idx_fault_ticket_station ON station_fault_ticket(station_id,id);

CREATE TABLE station_fault_ticket_record (
    ticket_id BIGINT NOT NULL,
    revision INT NOT NULL,
    actor_id BIGINT NOT NULL,
    assignee_id BIGINT NULL,
    action VARCHAR(12) NOT NULL,
    note VARCHAR(500) NOT NULL,
    recorded_ms BIGINT NOT NULL,
    PRIMARY KEY(ticket_id,revision),
    FOREIGN KEY (ticket_id) REFERENCES station_fault_ticket(id),
    FOREIGN KEY (actor_id) REFERENCES sys_admin(id),
    FOREIGN KEY (assignee_id) REFERENCES sys_admin(id),
    CONSTRAINT ck_fault_ticket_action CHECK ((action='ASSIGN' AND assignee_id IS NOT NULL)
        OR (action IN ('CREATE','SUBMIT','RETURN','ACCEPT') AND assignee_id IS NULL))
);
