package com.starcharge.server.admin;

public final class StationRateSql {
    public static final String RULE_FOR_STATION = "SELECT id FROM charge_price_rule WHERE station_id=";
    public static final String LATEST_RULE = ">=effective_at ORDER BY effective_at DESC LIMIT 1";
    public static final String DAILY_OR_SPECIAL = " AND p.day_key IN ('DAILY',";
    public static final String LATEST_PERIOD = ">=p.start_time ORDER BY CASE WHEN p.day_key='DAILY' THEN 1 ELSE 0 END,p.start_time DESC LIMIT 1";

    private StationRateSql() {}
}
