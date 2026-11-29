CREATE TABLE charge_owner (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    phone VARCHAR(11) NOT NULL UNIQUE,
    password_hash VARCHAR(60) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    failures INT NOT NULL DEFAULT 0,
    locked_until BIGINT NOT NULL DEFAULT 0,
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE owner_sms_challenge (
    phone VARCHAR(11) NOT NULL,
    purpose VARCHAR(12) NOT NULL,
    code_hash VARCHAR(60),
    sent_at BIGINT NOT NULL DEFAULT 0,
    attempts INT NOT NULL DEFAULT 0,
    PRIMARY KEY (phone, purpose)
);

CREATE TABLE owner_sms_quota (
    source_key VARCHAR(64) NOT NULL PRIMARY KEY,
    window_start BIGINT NOT NULL DEFAULT 0,
    sent_count INT NOT NULL DEFAULT 0
);
