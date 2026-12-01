CREATE INDEX idx_station_order_created ON charge_order(station_id,created_ms);
CREATE INDEX idx_station_order_ended ON charge_order(station_id,ended_ms);
CREATE INDEX idx_alarm_device_opened ON device_alarm(device_id,opened_ms);
