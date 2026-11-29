-- 平台授权独立于租户授权。角色字典行同时用于序列化首次平台账号初始化。
INSERT INTO sys_role (role_code) VALUES ('PLATFORM_ADMIN');
CREATE TABLE sys_platform_admin (
    admin_id BIGINT NOT NULL PRIMARY KEY,
    FOREIGN KEY (admin_id) REFERENCES sys_admin(id)
);
ALTER TABLE sys_operation_log MODIFY COLUMN station_id BIGINT NULL;
ALTER TABLE sys_operation_log MODIFY COLUMN old_published BOOLEAN NULL;
ALTER TABLE sys_operation_log MODIFY COLUMN new_published BOOLEAN NULL;
ALTER TABLE sys_operation_log ADD COLUMN reason VARCHAR(255) NULL;
ALTER TABLE sys_operation_log ADD COLUMN target_admin_id BIGINT NULL;
