-- 维护开关与连接状态分开管理。
ALTER TABLE charge_device ADD COLUMN maintenance_enabled BOOLEAN NOT NULL DEFAULT FALSE;
