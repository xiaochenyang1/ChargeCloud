ALTER TABLE sys_login_log ADD COLUMN admin_id BIGINT NULL;
ALTER TABLE sys_login_log ADD COLUMN tenant_id BIGINT NULL;

ALTER TABLE sys_login_log ADD CONSTRAINT ck_login_log_tenant_account CHECK (tenant_id IS NULL OR admin_id IS NOT NULL);
CREATE INDEX idx_login_log_tenant_time ON sys_login_log (tenant_id, create_time);
