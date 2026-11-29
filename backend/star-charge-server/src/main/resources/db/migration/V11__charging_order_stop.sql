CREATE TABLE charge_stop_command (
    command_id CHAR(36) NOT NULL PRIMARY KEY,
    order_no CHAR(36) NOT NULL UNIQUE,
    requested_ms BIGINT NOT NULL,
    expires_ms BIGINT NOT NULL,
    last_dispatch_ms BIGINT NOT NULL DEFAULT 0,
    dispatch_count INT NOT NULL DEFAULT 0,
    acknowledged BOOLEAN NOT NULL DEFAULT FALSE,
    completed_ms BIGINT,
    FOREIGN KEY (order_no) REFERENCES charge_start_command(order_no)
);

CREATE TABLE charge_stop_receipt (
    command_id CHAR(36) NOT NULL,
    evidence_hash CHAR(64) NOT NULL,
    received_ms BIGINT NOT NULL,
    evidence TEXT NOT NULL,
    PRIMARY KEY(command_id,evidence_hash),
    FOREIGN KEY (command_id) REFERENCES charge_stop_command(command_id)
);
