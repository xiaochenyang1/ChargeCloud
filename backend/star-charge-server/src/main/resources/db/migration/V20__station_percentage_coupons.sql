ALTER TABLE charge_coupon_campaign ADD COLUMN pay_percent INT NULL;
ALTER TABLE charge_coupon_campaign MODIFY COLUMN amount DECIMAL(10,2) NULL;
ALTER TABLE charge_coupon_campaign ADD CONSTRAINT ck_campaign_benefit CHECK (
    (amount IS NOT NULL AND amount > 0 AND pay_percent IS NULL)
    OR (amount IS NULL AND pay_percent IS NOT NULL AND pay_percent BETWEEN 1 AND 99)
);

ALTER TABLE charge_owner_coupon ADD COLUMN pay_percent INT NULL;
ALTER TABLE charge_owner_coupon MODIFY COLUMN amount DECIMAL(10,2) NULL;
ALTER TABLE charge_owner_coupon ADD CONSTRAINT ck_owner_coupon_benefit CHECK (
    (amount IS NOT NULL AND amount > 0 AND pay_percent IS NULL)
    OR (amount IS NULL AND pay_percent IS NOT NULL AND pay_percent BETWEEN 1 AND 99)
);
