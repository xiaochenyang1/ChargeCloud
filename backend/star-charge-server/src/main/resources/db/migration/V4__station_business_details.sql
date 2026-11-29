ALTER TABLE charge_station ADD COLUMN longitude DECIMAL(9,6) NULL;
ALTER TABLE charge_station ADD COLUMN latitude DECIMAL(8,6) NULL;
ALTER TABLE charge_station ADD COLUMN opening_hours VARCHAR(128) NULL;
ALTER TABLE charge_station ADD COLUMN contact_phone VARCHAR(32) NULL;
ALTER TABLE charge_station ADD COLUMN operating_status VARCHAR(16) NOT NULL DEFAULT 'OPEN';
