CREATE TABLE member_coupon_offer (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    station_id BIGINT NOT NULL,
    station_name VARCHAR(128) NOT NULL,
    name VARCHAR(64) NOT NULL,
    amount DECIMAL(10,2),
    pay_percent INT,
    minimum_amount DECIMAL(10,2) NOT NULL,
    valid_days INT NOT NULL,
    UNIQUE (tenant_id,id),
    UNIQUE (station_id,id),
    FOREIGN KEY (tenant_id,station_id) REFERENCES charge_station(tenant_id,id),
    CHECK (minimum_amount >= 0 AND valid_days BETWEEN 1 AND 3650),
    CHECK ((amount IS NOT NULL AND amount > 0 AND pay_percent IS NULL)
        OR (amount IS NULL AND pay_percent IS NOT NULL AND pay_percent BETWEEN 1 AND 99))
);

ALTER TABLE member_plan ADD COLUMN gift_coupon_id BIGINT;
ALTER TABLE member_plan ADD CONSTRAINT fk_plan_coupon_offer FOREIGN KEY (tenant_id,gift_coupon_id) REFERENCES member_coupon_offer(tenant_id,id);
ALTER TABLE member_purchase ADD COLUMN gift_coupon_id BIGINT;
ALTER TABLE member_purchase ADD CONSTRAINT fk_purchase_coupon_offer FOREIGN KEY (tenant_id,gift_coupon_id) REFERENCES member_coupon_offer(tenant_id,id);
ALTER TABLE member_purchase ADD CONSTRAINT uk_purchase_coupon_terms UNIQUE (owner_id,purchase_no,gift_coupon_id);

ALTER TABLE charge_owner_coupon ADD COLUMN membership_purchase_no CHAR(33);
ALTER TABLE charge_owner_coupon ADD COLUMN gift_coupon_id BIGINT;
ALTER TABLE charge_owner_coupon ADD CONSTRAINT uk_coupon_member_purchase UNIQUE (membership_purchase_no);
ALTER TABLE charge_owner_coupon ADD CONSTRAINT fk_coupon_purchase_terms FOREIGN KEY (owner_id,membership_purchase_no,gift_coupon_id) REFERENCES member_purchase(owner_id,purchase_no,gift_coupon_id);
ALTER TABLE charge_owner_coupon ADD CONSTRAINT fk_coupon_offer_station FOREIGN KEY (station_id,gift_coupon_id) REFERENCES member_coupon_offer(station_id,id);
ALTER TABLE charge_owner_coupon ADD CONSTRAINT ck_owner_coupon_source_v24 CHECK (
    (membership_purchase_no IS NULL AND gift_coupon_id IS NULL AND campaign_id IS NULL AND source_order IS NOT NULL AND issued_by IS NOT NULL AND request_id IS NOT NULL)
    OR (membership_purchase_no IS NULL AND gift_coupon_id IS NULL AND campaign_id IS NOT NULL AND source_order IS NULL AND issued_by IS NULL AND request_id IS NULL)
    OR (membership_purchase_no IS NOT NULL AND gift_coupon_id IS NOT NULL AND campaign_id IS NULL AND source_order IS NULL AND issued_by IS NULL AND request_id IS NULL)
);
ALTER TABLE charge_owner_coupon DROP CONSTRAINT ck_owner_coupon_source;
