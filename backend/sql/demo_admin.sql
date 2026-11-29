-- 仅用于专用开发库。在 V2 和 demo.sql 执行后手动导入。
-- 示例密码见 README 的 Apifox 联调说明，正式迁移不创建测试账号。
BEGIN;

INSERT INTO sys_admin (username, password_hash)
SELECT 'demo_admin_a', '$2y$10$7RDPxBhyekJFkVu6gwF7NeZKnald1XAvNNa.FJZdbfEss6cvyV9GO'
WHERE NOT EXISTS (SELECT 1 FROM sys_admin WHERE username = 'demo_admin_a');

INSERT INTO sys_admin (username, password_hash)
SELECT 'demo_admin_b', '$2y$10$Se73tzXU.v5Cn/UQqqiBUuU1FlXFHOBH3CuE8I1YC5QzRdjXn47Bu'
WHERE NOT EXISTS (SELECT 1 FROM sys_admin WHERE username = 'demo_admin_b');

INSERT INTO sys_admin_tenant (admin_id, tenant_id)
SELECT a.id, t.id FROM sys_admin a JOIN operator_tenant t
  ON (a.username = 'demo_admin_a' AND t.tenant_code = 'DEMO_A')
  OR (a.username = 'demo_admin_b' AND t.tenant_code = 'DEMO_B')
WHERE NOT EXISTS (SELECT 1 FROM sys_admin_tenant b WHERE b.admin_id = a.id AND b.tenant_id = t.id);

INSERT INTO sys_admin_role (admin_id, tenant_id, role_id)
SELECT a.id, t.id, r.id FROM sys_admin a JOIN operator_tenant t
  ON (a.username = 'demo_admin_a' AND t.tenant_code = 'DEMO_A')
  OR (a.username = 'demo_admin_b' AND t.tenant_code = 'DEMO_B')
JOIN sys_role r ON r.role_code = 'OPERATOR_ADMIN'
WHERE NOT EXISTS (SELECT 1 FROM sys_admin_role b WHERE b.admin_id = a.id AND b.tenant_id = t.id AND b.role_id = r.id);

COMMIT;
