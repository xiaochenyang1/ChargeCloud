ALTER TABLE charge_coupon_campaign ADD COLUMN level_reserved BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE charge_coupon_campaign ADD COLUMN benefit_revision INT NOT NULL DEFAULT 0;
ALTER TABLE charge_coupon_campaign ADD COLUMN min_level_rank INT NULL;
ALTER TABLE charge_coupon_campaign ADD CONSTRAINT ck_campaign_level_benefit CHECK (
    (benefit_revision = 0 AND level_reserved = FALSE AND min_level_rank IS NULL)
    OR (benefit_revision > 0 AND (min_level_rank IS NULL OR min_level_rank BETWEEN 1 AND 20))
);
CREATE INDEX idx_campaign_tenant_page ON charge_coupon_campaign (tenant_id, id);
