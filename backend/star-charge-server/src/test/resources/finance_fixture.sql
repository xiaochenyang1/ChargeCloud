-- V15-compatible historical records. The payment was posted after midnight.
INSERT INTO charge_owner(phone,password_hash) VALUES ('13900006543','fixture');
INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)
SELECT '11111111-0000-0000-0000-000000000001',u.id,'11111111-0000-0000-0000-000000000002',d.station_id,d.tenant_id,d.id,g.id,'对账验收站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,'COMPLETED',1794326370000
FROM charge_gun g JOIN charge_device d ON d.id=g.device_id JOIN charge_owner u ON u.phone='13900006543' WHERE d.device_code='DEMO_A-PILE-01';
INSERT INTO charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)
VALUES('11111111-0000-0000-0000-000000000001','11111111-0000-0000-0000-000000000003',1794326370000,6.515,4.51,1.95,0,1,5.46);
INSERT INTO payment_order(payment_no,order_no,tenant_id,app_id,seller_id,amount,state,created_ms,expires_ms,next_check_ms)
SELECT '11111111111111111111111111111111',order_no,tenant_id,'2026000001','2088000001',5.46,'PAID',1794326370000,1794326370000,0 FROM charge_order WHERE order_no='11111111-0000-0000-0000-000000000001';
INSERT INTO payment_record(payment_no,tenant_id,order_no,trade_no,amount,recorded_ms)
SELECT payment_no,tenant_id,order_no,'2026111001',amount,1794326480000 FROM payment_order WHERE payment_no='11111111111111111111111111111111';
INSERT INTO refund_order(refund_no,tenant_id,order_no,payment_no,request_id,amount,reason,state,created_ms)
SELECT '22222222222222222222222222222222',tenant_id,order_no,payment_no,'11111111-0000-0000-0000-000000000004',2.00,'验收','REFUNDED',1794326370000 FROM payment_order WHERE payment_no='11111111111111111111111111111111';
INSERT INTO refund_record(refund_no,tenant_id,payment_no,trade_no,amount,recorded_ms)
SELECT refund_no,tenant_id,payment_no,'2026111001',amount,1794326370000 FROM refund_order WHERE refund_no='22222222222222222222222222222222';
INSERT INTO refund_order(refund_no,tenant_id,order_no,payment_no,request_id,amount,reason,state,created_ms)
SELECT '33333333333333333333333333333333',tenant_id,order_no,payment_no,'11111111-0000-0000-0000-000000000005',3.46,'验收','REFUNDED',1794326370000 FROM payment_order WHERE payment_no='11111111111111111111111111111111';
INSERT INTO refund_record(refund_no,tenant_id,payment_no,trade_no,amount,recorded_ms)
SELECT refund_no,tenant_id,payment_no,'2026111001',amount,1794326370000 FROM refund_order WHERE refund_no='33333333333333333333333333333333';
