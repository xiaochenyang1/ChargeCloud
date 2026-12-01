CREATE INDEX idx_station_coupon_issued ON charge_owner_coupon(station_id,issued_ms);
CREATE INDEX idx_station_coupon_used ON charge_owner_coupon(station_id,used_ms);
