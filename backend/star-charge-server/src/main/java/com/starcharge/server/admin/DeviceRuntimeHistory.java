package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceRuntimeHistory {
    private static final ZoneOffset BEIJING = ZoneOffset.ofHours(8);
    private static final String ORDER_SCOPE = "o.device_id=? AND o.station_id=? AND o.tenant_id=?";
    private static final String SESSION = " LEFT JOIN charge_start_command c ON c.order_no=o.order_no";
    private static final String ORDER_FIELDS = "o.gun_no,o.order_no,c.session_id";
    private static final String ALARM_FIELDS = "NULLIF(a.gun_no,'') AS gun_no,a.order_no,a.session_id,a.kind AS alarm_kind";
    private static final String ALARMS = " FROM device_alarm a LEFT JOIN charge_order o ON o.order_no=a.order_no"
            + " AND o.device_id=a.device_id AND o.station_id=? AND o.tenant_id=?"
            + " WHERE a.device_id=? AND (a.order_no IS NULL OR o.id IS NOT NULL)";
    private static final Comparator<RuntimeEvent> NEWEST = Comparator
            .comparingLong((RuntimeEvent event) -> event.epochMs)
            .thenComparing(event -> event.kind).thenComparingLong(event -> event.sourceId).reversed();

    private final JdbcTemplate db;
    private final AdminStationService stations;

    DeviceRuntimeHistory(JdbcTemplate db, AdminStationService stations) {
        this.db = db;
        this.stations = stations;
    }

    @Transactional(readOnly = true)
    public RuntimeHistoryPage list(long actor, long stationId, long deviceId, LocalDate from, LocalDate to,
            Group group, String gunNo, String before, int size) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        List<String> codes = db.queryForList("SELECT device_code FROM charge_device WHERE id=? AND station_id=? AND tenant_id=?",
                String.class, deviceId, stationId, station.tenantId);
        if (codes.isEmpty()) throw AdminProblem.notFound();
        if (from.getYear() < 1 || to.getYear() > 9999 || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= 31) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "查询范围最多 31 天（含起止日）");
        }
        long begin = from.atStartOfDay().toInstant(BEIJING).toEpochMilli();
        long end = to.plusDays(1).atStartOfDay().toInstant(BEIJING).toEpochMilli();
        Cursor cursor = before == null ? null : Cursor.parse(before);
        List<RuntimeEvent> candidates = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            if (group == null || group == kind.group) {
                candidates.addAll(query(kind, station, deviceId, gunNo, begin, end, cursor, size + 1));
            }
        }
        candidates.sort(NEWEST);
        List<RuntimeEvent> items = new ArrayList<>(candidates.subList(0, Math.min(size, candidates.size())));
        return new RuntimeHistoryPage(station.getName(), codes.get(0), items,
                candidates.size() > size ? items.get(size - 1).cursor() : null);
    }

    private List<RuntimeEvent> query(Kind kind, AdminStation station, long deviceId, String gunNo, long begin, long end,
            Cursor cursor, int limit) {
        boolean alarm = kind.group == Group.ALARM;
        String id = alarm ? "a.id" : kind == Kind.METER_SAMPLE ? "m.id" : "o.id";
        String gun = alarm ? "a.gun_no" : "o.gun_no";
        String time = kind.timeColumn;
        StringBuilder sql = new StringBuilder("SELECT ").append(id).append(" AS source_id,")
                .append(time).append(" AS event_ms,");
        if (alarm) {
            sql.append(ALARM_FIELDS).append(kind == Kind.ALARM_RESOLVED ? ",a.verification" : ",NULL AS verification")
                    .append(ALARMS);
        } else {
            sql.append(ORDER_FIELDS);
            if (kind == Kind.METER_SAMPLE) sql.append(",m.meter_kwh,m.power_kw,m.voltage_v,m.current_a");
            sql.append(" FROM charge_order o").append(SESSION);
            if (kind == Kind.METER_SAMPLE) {
                sql.append(" JOIN charge_order_energy_record m ON m.order_no=o.order_no AND m.valid_reading=TRUE");
            }
            sql.append(" WHERE ").append(ORDER_SCOPE);
        }
        List<Object> args = new ArrayList<>(alarm ? Arrays.asList(station.getId(), station.tenantId, deviceId, begin, end)
                : Arrays.asList(deviceId, station.getId(), station.tenantId, begin, end));
        sql.append(" AND ").append(time).append(">=? AND ").append(time).append("<?");
        if (gunNo != null) {
            sql.append(" AND ").append(gun).append("=?");
            args.add(gunNo);
        }
        if (cursor != null) {
            int kindOrder = kind.compareTo(cursor.kind);
            sql.append(" AND (").append(time).append(kindOrder < 0 ? "<=?" : "<?");
            args.add(cursor.time);
            if (kindOrder == 0) {
                sql.append(" OR (").append(time).append("=? AND ").append(id).append("<?)");
                args.add(cursor.time);
                args.add(cursor.id);
            }
            sql.append(")");
        }
        sql.append(" ORDER BY ").append(time).append(" DESC,").append(id).append(" DESC LIMIT ?");
        args.add(limit);
        return db.query(sql.toString(), (row, index) -> new RuntimeEvent(kind, row), args.toArray());
    }

    public enum Group { SESSION, METER, ALARM }

    public enum Kind {
        SESSION_STARTED(Group.SESSION, "o.started_ms"), SESSION_ENDED(Group.SESSION, "o.ended_ms"),
        METER_SAMPLE(Group.METER, "m.sampled_ms"), ALARM_OPENED(Group.ALARM, "a.opened_ms"),
        ALARM_RESOLVED(Group.ALARM, "a.recovered_ms");

        final Group group;
        final String timeColumn;

        Kind(Group group, String timeColumn) {
            this.group = group;
            this.timeColumn = timeColumn;
        }
    }

    private static class Cursor {
        final long time, id;
        final Kind kind;

        Cursor(long time, Kind kind, long id) {
            this.time = time;
            this.kind = kind;
            this.id = id;
        }

        static Cursor parse(String value) {
            String[] parts = value.split(":", -1);
            try {
                if (parts.length == 3) {
                    long id = Long.parseLong(parts[2]);
                    if (id > 0) return new Cursor(Long.parseLong(parts[0]), Kind.valueOf(parts[1]), id);
                }
            } catch (IllegalArgumentException invalid) {
                throw invalidCursor();
            }
            throw invalidCursor();
        }

        private static AdminProblem invalidCursor() {
            return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "设备运行历史分页游标无效");
        }
    }

    public static class RuntimeHistoryPage {
        public final String stationName, deviceCode;
        public final List<RuntimeEvent> items;
        @Schema(nullable = true, description = "下一页的 before 值；续页需保持原筛选条件")
        public final String nextBefore;

        RuntimeHistoryPage(String stationName, String deviceCode, List<RuntimeEvent> items, String nextBefore) {
            this.stationName = stationName;
            this.deviceCode = deviceCode;
            this.items = items;
            this.nextBefore = nextBefore;
        }
    }

    public static class RuntimeEvent {
        private final long epochMs, sourceId;
        public final Kind kind;
        @Schema(description = "与 kind 组合唯一的来源记录标识")
        public final String eventId;
        @Schema(description = "事件发生时间，北京时间（+08:00）")
        public final OffsetDateTime occurredAt;
        @Schema(nullable = true, description = "整桩告警时为空")
        public final String gunNo;
        @Schema(nullable = true)
        public final String orderNo, sessionId;
        @Schema(nullable = true, description = "仅告警事件有类型")
        public final String alarmKind;
        @Schema(nullable = true, description = "仅启停超时核实时给出核实结果，不表示硬件恢复")
        public final String verification;
        public final RuntimeMeter meter;

        RuntimeEvent(Kind kind, ResultSet row) throws SQLException {
            this.kind = kind;
            this.sourceId = row.getLong("source_id");
            this.epochMs = row.getLong("event_ms");
            this.eventId = Long.toString(sourceId);
            this.occurredAt = Instant.ofEpochMilli(epochMs).atOffset(BEIJING);
            this.gunNo = row.getString("gun_no");
            this.orderNo = row.getString("order_no");
            this.sessionId = row.getString("session_id");
            this.alarmKind = kind.group == Group.ALARM ? row.getString("alarm_kind") : null;
            this.verification = kind.group == Group.ALARM ? row.getString("verification") : null;
            this.meter = kind == Kind.METER_SAMPLE ? new RuntimeMeter(row) : null;
        }

        String cursor() { return epochMs + ":" + kind + ":" + sourceId; }
    }

    @Schema(type = "object", nullable = true, description = "仅有效计量采样事件包含读数")
    public static class RuntimeMeter {
        @Schema(description = "累计表读数（kWh），不是本次会话电量")
        public final BigDecimal meterKwh;
        public final BigDecimal powerKw, voltageV, currentA;

        RuntimeMeter(ResultSet row) throws SQLException {
            this.meterKwh = row.getBigDecimal("meter_kwh");
            this.powerKw = row.getBigDecimal("power_kw");
            this.voltageV = row.getBigDecimal("voltage_v");
            this.currentA = row.getBigDecimal("current_a");
        }
    }
}
