-- 一个站点可有多个草稿。发布时分配站内版本号及北京时间的生效时刻。
CREATE TABLE charge_price_rule (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    station_id BIGINT NOT NULL,
    name VARCHAR(80) NOT NULL,
    revision INT NOT NULL DEFAULT 1,
    version_no INT,
    effective_at DATETIME,
    CONSTRAINT fk_price_station FOREIGN KEY (station_id) REFERENCES charge_station(id),
    CONSTRAINT uk_price_version UNIQUE (station_id, version_no),
    CONSTRAINT uk_price_effective UNIQUE (station_id, effective_at),
    CONSTRAINT ck_price_publication CHECK ((version_no IS NULL AND effective_at IS NULL) OR
                                          (version_no IS NOT NULL AND effective_at IS NOT NULL))
);
CREATE INDEX idx_price_station_cursor ON charge_price_rule (station_id, id);

-- DAILY 是常规日，节假日用 YYYY-MM-DD。每组从 00:00 开始，下一条起点即本段终点。
CREATE TABLE charge_price_period (
    rule_id BIGINT NOT NULL,
    day_key VARCHAR(10) NOT NULL,
    start_time CHAR(5) NOT NULL,
    band VARCHAR(8) NOT NULL,
    electricity_rate DECIMAL(8,4) NOT NULL,
    service_rate DECIMAL(8,4) NOT NULL,
    PRIMARY KEY (rule_id, day_key, start_time),
    CONSTRAINT fk_price_period_rule FOREIGN KEY (rule_id) REFERENCES charge_price_rule(id) ON DELETE CASCADE,
    CONSTRAINT ck_price_rates CHECK (electricity_rate >= 0 AND service_rate >= 0),
    CONSTRAINT ck_price_band CHECK (band IN ('PEAK','FLAT','VALLEY'))
);
