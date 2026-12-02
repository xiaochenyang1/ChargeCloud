package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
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
public class DeviceOperationLogs {
    private static final ZoneOffset BEIJING = ZoneOffset.ofHours(8);
    private static final Comparator<DeviceOperationEntry> NEWEST = Comparator
            .comparing((DeviceOperationEntry entry) -> entry.requestedAt)
            .thenComparing(entry -> entry.commandId).thenComparing(entry -> entry.action).reversed();
    private final JdbcTemplate db;
    private final AdminStationService stations;

    DeviceOperationLogs(JdbcTemplate db, AdminStationService stations) {
        this.db = db;
        this.stations = stations;
    }

    @Transactional(readOnly = true)
    public DeviceOperationPage list(long actor, long stationId, LocalDate from, LocalDate to,
            Action action, String deviceCode, String before, int size) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        if (from.getYear() < 1 || to.getYear() > 9999 || to.isBefore(from) || ChronoUnit.DAYS.between(from, to) >= 31) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "查询范围最多 31 天（含起止日）");
        }
        Cursor cursor = before == null ? null : Cursor.parse(before);
        long begin = from.atStartOfDay().toInstant(BEIJING).toEpochMilli();
        long end = to.plusDays(1).atStartOfDay().toInstant(BEIJING).toEpochMilli();
        List<DeviceOperationEntry> candidates = new ArrayList<>();
        for (Action kind : Action.values()) {
            if (action == null || action == kind) {
                candidates.addAll(query(station, begin, end, kind, deviceCode, cursor, size + 1));
            }
        }
        candidates.sort(NEWEST);
        List<DeviceOperationEntry> items = new ArrayList<>(candidates.subList(0, Math.min(size, candidates.size())));
        String next = candidates.size() > size ? Cursor.from(items.get(size - 1)) : null;
        return new DeviceOperationPage(station.getName(), items, next);
    }

    private List<DeviceOperationEntry> query(AdminStation station, long begin, long end, Action action,
            String deviceCode, Cursor cursor, int limit) {
        boolean stop = action == Action.STOP;
        String time = stop ? "c.requested_ms" : "o.created_ms";
        String receipts = stop ? "charge_stop_receipt" : "charge_start_receipt";
        StringBuilder query = new StringBuilder("SELECT p.*, "
                + "(SELECT COUNT(*) FROM " + receipts + " r WHERE r.command_id=p.command_id) AS receipt_count, "
                + "(SELECT MAX(r.received_ms) FROM " + receipts + " r WHERE r.command_id=p.command_id) AS last_receipt_ms "
                + "FROM (SELECT c.command_id,o.order_no," + (stop ? "a" : "c") + ".session_id,o.device_code,o.gun_no,"
                + time + " AS requested_ms,"
                + "c.expires_ms,c.dispatch_count,NULLIF(c.last_dispatch_ms,0) AS last_dispatch_ms,c.acknowledged,"
                + (stop ? "c.completed_ms" : "NULL") + " AS completed_ms FROM charge_order o "
                + (stop ? "JOIN charge_stop_command c ON c.order_no=o.order_no "
                        + "JOIN charge_start_command a ON a.order_no=o.order_no "
                        : "JOIN charge_start_command c ON c.order_no=o.order_no ")
                + "WHERE o.station_id=? AND o.tenant_id=? AND " + time + ">=? AND " + time + "<?");
        List<Object> args = new ArrayList<>(Arrays.asList(station.getId(), station.tenantId, begin, end));
        if (deviceCode != null) {
            query.append(" AND o.device_code=?");
            args.add(deviceCode);
        }
        if (cursor != null) {
            query.append(" AND (").append(time).append("<? OR (").append(time).append("=? AND ")
                    .append("c.command_id").append(action.compareTo(cursor.action) < 0 ? "<=?))" : "<?))");
            args.add(cursor.requestedMs);
            args.add(cursor.requestedMs);
            args.add(cursor.commandId);
        }
        query.append(" ORDER BY ").append(time).append(" DESC,c.command_id DESC LIMIT ?) p");
        args.add(limit);
        return db.query(query.toString(), (row, index) -> new DeviceOperationEntry(action, row), args.toArray());
    }

    private static OffsetDateTime dateTime(ResultSet row, String column) throws SQLException {
        long milliseconds = row.getLong(column);
        return row.wasNull() ? null : Instant.ofEpochMilli(milliseconds).atOffset(BEIJING);
    }

    private static class Cursor {
        final long requestedMs;
        final String commandId;
        final Action action;

        Cursor(long requestedMs, String commandId, Action action) {
            this.requestedMs = requestedMs;
            this.commandId = commandId;
            this.action = action;
        }

        static String from(DeviceOperationEntry entry) {
            return entry.requestedAt.toInstant().toEpochMilli() + ":" + entry.commandId + ":" + entry.action;
        }

        static Cursor parse(String input) {
            String[] parts = input.split(":", -1);
            try {
                if (parts.length == 3 && parts[1].matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) {
                    return new Cursor(Long.parseLong(parts[0]), parts[1], Action.valueOf(parts[2]));
                }
            } catch (IllegalArgumentException invalid) {
                throw invalidCursor();
            }
            throw invalidCursor();
        }

        private static AdminProblem invalidCursor() {
            return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_CURSOR", "设备操作日志分页游标无效");
        }
    }

    public enum Action { START, STOP }

    public static class DeviceOperationPage {
        public final String stationName;
        public final List<DeviceOperationEntry> items;
        @Schema(nullable = true, description = "有更早日志时传回下一页的 before 参数，保持原筛选条件")
        public final String nextBefore;

        DeviceOperationPage(String stationName, List<DeviceOperationEntry> items, String nextBefore) {
            this.stationName = stationName;
            this.items = items;
            this.nextBefore = nextBefore;
        }
    }

    public static class DeviceOperationEntry {
        public final Action action;
        public final String commandId, orderNo, sessionId, deviceCode, gunNo;
        @Schema(description = "启动取订单创建时间，停止取停充请求时间；均为北京时间")
        public final OffsetDateTime requestedAt;
        public final OffsetDateTime expiresAt;
        @Schema(description = "服务端登记的下发次数，含会话状态查询；不证明设备已接收或已执行")
        public final int dispatchCount;
        @Schema(nullable = true, description = "最近登记下发时间；无登记时为空")
        public final OffsetDateTime lastDispatchAt;
        @Schema(description = "是否登记设备接收确认（ACK）；不代表执行结果")
        public final boolean acknowledged;
        @Schema(description = "归档的去重回执数，包括未知结果或未通过状态核对的回执")
        public final long receiptCount;
        @Schema(nullable = true, description = "最近归档回执的服务端接收时间")
        public final OffsetDateTime lastReceiptAt;
        @Schema(nullable = true, description = "停止指令关联会话经核对的结束事件时间；启动或未确认结束时为空")
        public final OffsetDateTime stopCompletedAt;

        DeviceOperationEntry(Action action, ResultSet row) throws SQLException {
            this.action = action;
            this.commandId = row.getString("command_id");
            this.orderNo = row.getString("order_no");
            this.sessionId = row.getString("session_id");
            this.deviceCode = row.getString("device_code");
            this.gunNo = row.getString("gun_no");
            this.requestedAt = dateTime(row, "requested_ms");
            this.expiresAt = dateTime(row, "expires_ms");
            this.dispatchCount = row.getInt("dispatch_count");
            this.lastDispatchAt = dateTime(row, "last_dispatch_ms");
            this.acknowledged = row.getBoolean("acknowledged");
            this.receiptCount = row.getLong("receipt_count");
            this.lastReceiptAt = dateTime(row, "last_receipt_ms");
            this.stopCompletedAt = dateTime(row, "completed_ms");
        }
    }
}
