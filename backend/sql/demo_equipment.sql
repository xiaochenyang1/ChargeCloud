-- 可选演示数据。仅在已执行 V5 和 demo.sql 的专用开发库手动运行。
-- 甲乙各一个设备、各一把枪。再次运行会保留原编号、资料和二维码。
BEGIN;

INSERT INTO charge_device (tenant_id, station_id, device_code, name, manufacturer, model)
SELECT t.id, s.id, CONCAT(t.tenant_code, '-PILE-01'), '示例直流桩', '示例厂商', 'DC-60'
FROM operator_tenant t JOIN charge_station s ON s.tenant_id = t.id
WHERE t.tenant_code IN ('DEMO_A', 'DEMO_B') AND s.station_code = 'S01'
  AND NOT EXISTS (SELECT 1 FROM charge_device d WHERE d.device_code = CONCAT(t.tenant_code, '-PILE-01'));

INSERT INTO charge_gun (device_id, gun_no, connector_type, max_power_kw, qr_token)
SELECT d.id, '01', 'DC', 60.00, UUID()
FROM charge_device d JOIN operator_tenant t ON t.id = d.tenant_id
JOIN charge_station s ON s.id = d.station_id AND s.tenant_id = t.id
WHERE t.tenant_code IN ('DEMO_A', 'DEMO_B') AND s.station_code = 'S01'
  AND d.device_code = CONCAT(t.tenant_code, '-PILE-01')
  AND NOT EXISTS (SELECT 1 FROM charge_gun g WHERE g.device_id = d.id AND g.gun_no = '01');

COMMIT;
