package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationUtilization {
    static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;
    private final Clock clock;

    StationUtilization(JdbcTemplate db, AdminStationService stations, OperatorService operators, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
        this.clock = clock;
    }

    public static class UtilizationFigures {
        @Schema(description = "各枪位已登记时长之和（毫秒，包含离线枪位）")
        public long capacityMs;
        @Schema(description = "各枪位已知开始时间的充电会话占用时长（毫秒，同枪重叠区间只计一次）")
        public long occupiedMs;

        @Schema(description = "占用时长除以登记时长，百分数保留两位且不带百分号；无分母为 null", nullable = true, example = "12.50")
        public String getUtilizationPercent() {
            return capacityMs == 0 ? null : BigDecimal.valueOf(occupiedMs).movePointRight(2)
                    .divide(BigDecimal.valueOf(capacityMs), 2, RoundingMode.HALF_UP).toPlainString();
        }

        void add(UtilizationFigures figures) {
            capacityMs += figures.capacityMs;
            occupiedMs += figures.occupiedMs;
        }
    }

    public static class UtilizationDay extends UtilizationFigures {
        public final LocalDate day;
        private final long start, end;

        UtilizationDay(LocalDate day, long asOfMs) {
            this.day = day;
            start = midnight(day);
            end = Math.min(midnight(day.plusDays(1)), asOfMs);
        }

        long overlap(long from, long to) {
            return Math.max(0, Math.min(end, to) - Math.max(start, from));
        }
    }

    public static class DeviceUtilization extends UtilizationFigures {
        public final String deviceId, deviceCode, deviceName;
        @Schema(description = "统计结束前已登记的枪位数")
        public int gunCount;

        DeviceUtilization(long id, String code, String name) {
            deviceId = Long.toString(id);
            deviceCode = code;
            deviceName = name;
        }
    }

    public static class StationUtilizationReport {
        public final String stationId, stationName;
        public final LocalDate from, to;
        @Schema(description = "查询时的快照时刻（Unix 毫秒）；当日只累计到该时刻")
        public final long asOfMs;
        public final UtilizationFigures total = new UtilizationFigures();
        public final List<UtilizationDay> days = new ArrayList<>();
        public final List<DeviceUtilization> devices = new ArrayList<>();

        StationUtilizationReport(AdminStation station, LocalDate from, LocalDate to, long asOfMs) {
            stationId = Long.toString(station.getId());
            stationName = station.getName();
            this.from = from;
            this.to = to;
            this.asOfMs = asOfMs;
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new UtilizationDay(day, asOfMs));
        }
    }

    private static class GunWindow {
        final DeviceUtilization device;
        long occupiedUntil;

        GunWindow(DeviceUtilization device, long start) {
            this.device = device;
            occupiedUntil = start;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StationUtilizationReport report(long actor, long stationId, LocalDate from, LocalDate to) {
        return summarize(stations.equipmentStation(actor, stationId, false), from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long stationId, LocalDate from, LocalDate to) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        byte[] data = StationUtilizationWorkbook.write(summarize(station, from, to));
        operators.audit(actor, station.tenantId, stationId, "STATION_UTILIZATION_EXPORT", null, from + " ~ " + to);
        return data;
    }

    private StationUtilizationReport summarize(AdminStation station, LocalDate from, LocalDate to) {
        StationOperations.validateRange(from, to);
        StationUtilizationReport report = new StationUtilizationReport(station, from, to, clock.millis());
        long start = midnight(from), end = Math.min(midnight(to.plusDays(1)), report.asOfMs);
        Map<Long, DeviceUtilization> devices = new LinkedHashMap<>();
        Map<Long, GunWindow> guns = new HashMap<>();
        db.query("SELECT d.id AS device_id,d.device_code,d.name,g.id AS gun_id,g.create_time"
                        + " FROM charge_device d LEFT JOIN charge_gun g ON g.device_id=d.id"
                        + " WHERE d.tenant_id=? AND d.station_id=? ORDER BY d.id,g.id", row -> {
                    long deviceId = row.getLong("device_id");
                    if (!devices.containsKey(deviceId)) devices.put(deviceId,
                            new DeviceUtilization(deviceId, row.getString("device_code"), row.getString("name")));
                    Long gunId = row.getObject("gun_id", Long.class);
                    if (gunId == null || start >= end) return;
                    long registered = row.getObject("create_time", LocalDateTime.class).atZone(SHANGHAI).toInstant().toEpochMilli();
                    long open = Math.max(start, registered);
                    if (open >= end) return;
                    DeviceUtilization device = devices.get(deviceId);
                    device.gunCount++;
                    device.capacityMs += end - open;
                    for (UtilizationDay day : report.days) day.capacityMs += day.overlap(open, end);
                    guns.put(gunId, new GunWindow(device, open));
                }, station.tenantId, station.getId());
        if (!guns.isEmpty()) collectOccupied(station, start, end, report.days, guns);
        report.devices.addAll(devices.values());
        report.days.forEach(report.total::add);
        return report;
    }

    private void collectOccupied(AdminStation station, long start, long end, List<UtilizationDay> days, Map<Long, GunWindow> guns) {
        db.query("SELECT gun_id,device_id,started_ms,ended_ms FROM charge_order"
                        + " WHERE station_id=? AND tenant_id=? AND started_ms<?"
                        + " AND (ended_ms>? OR (ended_ms IS NULL AND active_gun_id=gun_id)) ORDER BY gun_id,started_ms", row -> {
                    GunWindow gun = guns.get(row.getLong("gun_id"));
                    if (gun == null || !gun.device.deviceId.equals(row.getString("device_id"))) return;
                    long opened = Math.max(gun.occupiedUntil, row.getLong("started_ms"));
                    Long closed = row.getObject("ended_ms", Long.class);
                    long until = closed == null ? end : Math.min(end, closed);
                    if (until <= opened) return;
                    gun.occupiedUntil = until;
                    gun.device.occupiedMs += until - opened;
                    for (UtilizationDay day : days) day.occupiedMs += day.overlap(opened, until);
                }, station.getId(), station.tenantId, end, start);
    }

    private static long midnight(LocalDate day) { return day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }
}
