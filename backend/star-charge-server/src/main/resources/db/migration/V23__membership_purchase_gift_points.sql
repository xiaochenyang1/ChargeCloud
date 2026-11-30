ALTER TABLE member_plan ADD COLUMN gift_points INT NOT NULL DEFAULT 0;
ALTER TABLE member_plan ADD CONSTRAINT ck_plan_gift_points CHECK (gift_points BETWEEN 0 AND 1000000);
ALTER TABLE member_purchase ADD COLUMN gift_points INT NOT NULL DEFAULT 0;
ALTER TABLE member_purchase ADD CONSTRAINT ck_purchase_gift_points CHECK (gift_points BETWEEN 0 AND 1000000);

ALTER TABLE member_point_entry ADD COLUMN gift_purchase_id BIGINT;
CREATE UNIQUE INDEX uk_point_purchase_gift ON member_point_entry(gift_purchase_id);
ALTER TABLE member_point_entry ADD CONSTRAINT ck_point_source_v23 CHECK (
    (gift_purchase_id IS NULL AND payment_no IS NOT NULL AND refund_no IS NULL AND points_delta > 0)
    OR (gift_purchase_id IS NULL AND payment_no IS NULL AND refund_no IS NOT NULL AND points_delta < 0)
    OR (gift_purchase_id IS NOT NULL AND gift_purchase_id = purchase_id AND payment_no IS NULL
        AND refund_no IS NULL AND rule_id IS NULL AND points_delta BETWEEN 1 AND 1000000)
);
ALTER TABLE member_point_entry DROP CONSTRAINT ck_member_point_source;
