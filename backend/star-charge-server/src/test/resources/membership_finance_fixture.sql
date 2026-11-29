-- Imported only by finance tests. The current catalog differs from the purchase snapshot.
INSERT INTO member_plan(tenant_id,request_id,name,price,duration_days,benefits,published)
SELECT id,UUID(),'新套餐价',29.90,30,'新权益',TRUE FROM operator_tenant WHERE tenant_code IN ('DEMO_A','DEMO_B');
INSERT INTO member_purchase(purchase_no,owner_id,tenant_id,plan_id,plan_revision,request_id,plan_name,price,duration_days,benefits,state,created_ms,trade_no,recorded_ms,channel_ms,starts_ms,ends_ms)
SELECT CASE WHEN t.tenant_code='DEMO_A' THEN 'Maaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa' ELSE 'Mbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb' END,
       u.id,t.id,p.id,1,UUID(),'购买时的月度套餐',19.90,30,'购买时的权益','PAID',1794326370000,
       CASE WHEN t.tenant_code='DEMO_A' THEN '20261110991' ELSE '20261110992' END,
       1794326480000,1794326370000,1794326480000,1796918480000
FROM member_plan p JOIN operator_tenant t ON t.id=p.tenant_id JOIN charge_owner u ON u.phone='13900006543' WHERE p.name='新套餐价';
INSERT INTO member_purchase(purchase_no,owner_id,tenant_id,plan_id,plan_revision,request_id,plan_name,price,duration_days,benefits,state,created_ms)
SELECT 'Mcccccccccccccccccccccccccccccccc',u.id,p.tenant_id,p.id,1,UUID(),p.name,p.price,p.duration_days,p.benefits,'PENDING',1794326370000
FROM member_plan p JOIN operator_tenant t ON t.id=p.tenant_id JOIN charge_owner u ON u.phone='13900006543' WHERE t.tenant_code='DEMO_A' AND p.name='新套餐价';
