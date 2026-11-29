CREATE TABLE sys_admin (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL UNIQUE,
    password_hash VARCHAR(100) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT TRUE,
    failed_attempts INT NOT NULL DEFAULT 0,
    locked_until DATETIME,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
);

CREATE TABLE sys_role (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    role_code VARCHAR(32) NOT NULL UNIQUE
);

INSERT INTO sys_role (role_code) VALUES ('OPERATOR_ADMIN'), ('STATION_MANAGER');

CREATE TABLE sys_admin_tenant (
    admin_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    PRIMARY KEY (admin_id, tenant_id),
    FOREIGN KEY (admin_id) REFERENCES sys_admin (id),
    FOREIGN KEY (tenant_id) REFERENCES operator_tenant (id)
);

-- 角色在授权的运营商范围内生效。
CREATE TABLE sys_admin_role (
    admin_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    PRIMARY KEY (admin_id, tenant_id, role_id),
    FOREIGN KEY (admin_id, tenant_id) REFERENCES sys_admin_tenant (admin_id, tenant_id),
    FOREIGN KEY (role_id) REFERENCES sys_role (id)
);

ALTER TABLE charge_station ADD CONSTRAINT uk_station_tenant_id UNIQUE (tenant_id, id);

CREATE TABLE sys_admin_station (
    admin_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    station_id BIGINT NOT NULL,
    PRIMARY KEY (admin_id, tenant_id, station_id),
    FOREIGN KEY (admin_id, tenant_id) REFERENCES sys_admin_tenant (admin_id, tenant_id),
    FOREIGN KEY (tenant_id, station_id) REFERENCES charge_station (tenant_id, id)
);

CREATE TABLE sys_login_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    username VARCHAR(64) NOT NULL,
    success BOOLEAN NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE sys_operation_log (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    admin_id BIGINT NOT NULL,
    tenant_id BIGINT NOT NULL,
    station_id BIGINT NOT NULL,
    operation VARCHAR(64) NOT NULL,
    old_published BOOLEAN NOT NULL,
    new_published BOOLEAN NOT NULL,
    create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
