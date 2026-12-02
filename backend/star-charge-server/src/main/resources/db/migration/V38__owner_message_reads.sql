CREATE TABLE owner_message_read (
    owner_id BIGINT NOT NULL,
    event_kind VARCHAR(24) NOT NULL,
    source_id BIGINT NOT NULL,
    read_ms BIGINT NOT NULL,
    PRIMARY KEY (owner_id,event_kind,source_id),
    CONSTRAINT fk_message_read_owner FOREIGN KEY (owner_id) REFERENCES charge_owner(id),
    CONSTRAINT ck_message_read_kind CHECK (event_kind IN ('CHARGING_STARTED','CHARGING_ENDED','PAYMENT','REFUND'))
);
