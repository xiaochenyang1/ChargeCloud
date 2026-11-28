-- 可选开发数据。请连接已完成迁移的专用开发库执行。
BEGIN;

INSERT INTO operator_tenant (tenant_code, name)
SELECT 'DEMO_A', '演示运营商甲'
WHERE NOT EXISTS (SELECT 1 FROM operator_tenant WHERE tenant_code = 'DEMO_A');

INSERT INTO operator_tenant (tenant_code, name)
SELECT 'DEMO_B', '演示运营商乙'
WHERE NOT EXISTS (SELECT 1 FROM operator_tenant WHERE tenant_code = 'DEMO_B');

INSERT INTO charge_station (tenant_id, station_code, name, city, address, published)
SELECT t.id, 'S01', '滨江示例站', '杭州', '滨江示例路 1 号', TRUE
FROM operator_tenant t WHERE t.tenant_code = 'DEMO_A'
AND NOT EXISTS (SELECT 1 FROM charge_station s WHERE s.tenant_id = t.id AND s.station_code = 'S01');

INSERT INTO charge_station (tenant_id, station_code, name, city, address, published)
SELECT t.id, 'S01', '城北示例站', '杭州', '城北示例路 2 号', TRUE
FROM operator_tenant t WHERE t.tenant_code = 'DEMO_B'
AND NOT EXISTS (SELECT 1 FROM charge_station s WHERE s.tenant_id = t.id AND s.station_code = 'S01');

INSERT INTO charge_station (tenant_id, station_code, name, city, address, published)
SELECT t.id, 'DRAFT', '未发布示例站', '杭州', '示例路 3 号', FALSE
FROM operator_tenant t WHERE t.tenant_code = 'DEMO_A'
AND NOT EXISTS (SELECT 1 FROM charge_station s WHERE s.tenant_id = t.id AND s.station_code = 'DRAFT');

COMMIT;
