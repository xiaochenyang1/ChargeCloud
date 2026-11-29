-- Extend finance_fixture.sql with a zero-cash bill in B and another owner's bill in A.
INSERT INTO charge_owner(phone,password_hash) VALUES ('13900006544','fixture');
INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)
SELECT 'bbbbbbbb-0000-0000-0000-000000000001',u.id,'bbbbbbbb-0000-0000-0000-000000000002',d.station_id,d.tenant_id,d.id,g.id,'钱包乙站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,'COMPLETED',1794326300000
FROM charge_gun g JOIN charge_device d ON d.id=g.device_id JOIN charge_owner u ON u.phone='13900006543' WHERE d.device_code='DEMO_B-PILE-01';
INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)
SELECT 'aaaaaaaa-0000-0000-0000-000000000001',u.id,'aaaaaaaa-0000-0000-0000-000000000002',d.station_id,d.tenant_id,d.id,g.id,'另一车主的站点快照',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,'COMPLETED',1794326300000
FROM charge_gun g JOIN charge_device d ON d.id=g.device_id JOIN charge_owner u ON u.phone='13900006544' WHERE d.device_code='DEMO_A-PILE-01';
INSERT INTO charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable) VALUES
('bbbbbbbb-0000-0000-0000-000000000001','bbbbbbbb-0000-0000-0000-000000000003',1794326370000,7,7,0,0,7,0),
('aaaaaaaa-0000-0000-0000-000000000001','aaaaaaaa-0000-0000-0000-000000000003',1794326370000,3,3,0,0,2.22,0.78);
INSERT INTO charge_owner_coupon(coupon_no,station_id,owner_id,source_order,issued_by,request_id,name,amount,minimum_amount,issued_ms,expires_ms,used_order,used_ms)
SELECT 'bbbbbbbb-0000-0000-0000-000000000004',o.station_id,o.owner_id,o.order_no,a.id,'bbbbbbbb-0000-0000-0000-000000000005','乙站十元券',10,0,1794326310000,1794400000000,o.order_no,1794326370000
FROM charge_order o JOIN sys_admin a ON a.username='demo_admin_b' WHERE o.order_no='bbbbbbbb-0000-0000-0000-000000000001';
INSERT INTO charge_start_command(command_id,order_no,session_id,expires_ms) SELECT UUID(),order_no,UUID(),created_ms+60000 FROM charge_order;
