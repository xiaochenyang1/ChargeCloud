package com.starcharge.server.admin;

import com.starcharge.server.admin.DeviceHeartbeatController.GunState;
import com.starcharge.server.admin.DeviceHeartbeatController.StartReceipt;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DeviceAlarms {
    private static final String SELECT = "SELECT a.*,d.device_code,d.name AS device_name FROM device_alarm a"
            + " JOIN charge_device d ON d.id=a.device_id WHERE d.station_id=?";
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final Clock clock;

    DeviceAlarms(JdbcTemplate db, AdminStationService stations, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.clock = clock;
    }

    public enum Kind { OFFLINE, GUN_FAULT, START_TIMEOUT, STOP_TIMEOUT, START_REJECTED, CHARGE_FAULT }
    public enum Source { DEVICE_REPORT, HEARTBEAT_TIMEOUT, COMMAND_TIMEOUT }
    public enum Verification { PENDING, STARTED, REJECTED, ENDED, CONFIRMED }
    public enum Severity { WARNING, CRITICAL }
    public enum Workflow { OPEN, PROCESSING, CLOSED }
    public enum Action { PROCESS, CLOSE }

    public static class AlarmAction {
        @NotNull public Action action;
        @NotBlank @Size(max = 500) public String note;
    }

    public static class Alarm {
        public final String id, deviceId, deviceCode, deviceName;
        @Schema(nullable = true) public final String gunNo;
        public final Kind kind;
        public final Source source;
        public final Severity severity;
        public final Workflow state;
        public final long openedAt;
        @Schema(nullable = true) public final Long recoveredAt;
        @Schema(nullable = true) public final String orderNo;
        @Schema(nullable = true) public final String sessionId;
        @Schema(nullable = true) public final String commandId;
        @Schema(nullable = true, description = "订单类告警的设备核实结果；与人工处理状态独立")
        public final Verification verification;
        @Schema(nullable = true, description = "服务端确认设备证据的 Unix 毫秒时间，非设备恢复时间")
        public final Long verifiedAt;

        Alarm(ResultSet row) throws SQLException {
            id = row.getString("id");
            deviceId = row.getString("device_id");
            deviceCode = row.getString("device_code");
            deviceName = row.getString("device_name");
            kind = Kind.valueOf(row.getString("kind"));
            gunNo = kind == Kind.OFFLINE ? null : row.getString("gun_no");
            source = Source.valueOf(row.getString("source"));
            severity = kind == Kind.GUN_FAULT || kind == Kind.CHARGE_FAULT ? Severity.CRITICAL : Severity.WARNING;
            state = Workflow.valueOf(row.getString("state"));
            openedAt = row.getLong("opened_ms");
            orderNo = row.getString("order_no");
            sessionId = row.getString("session_id");
            commandId = orderNo == null ? null : row.getString("command_key");
            String outcome = row.getString("verification");
            verification = outcome == null ? null : Verification.valueOf(outcome);
            Long resolved = row.getObject("recovered_ms", Long.class);
            recoveredAt = orderNo == null ? resolved : null;
            verifiedAt = verification == Verification.CONFIRMED ? Long.valueOf(openedAt)
                    : orderNo == null ? null : resolved;
        }
    }

    public static class AlarmPage {
        public final String stationName;
        public final List<Alarm> items;
        @Schema(nullable = true) public final String nextBeforeId;

        AlarmPage(String stationName, List<Alarm> rows, int size) {
            this.stationName = stationName;
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextBeforeId = more ? items.get(size - 1).id : null;
        }
    }

    public static class AlarmRecord {
        public final Action action;
        public final String actor, note;
        public final long recordedAt;

        AlarmRecord(ResultSet row) throws SQLException {
            action = Action.valueOf(row.getString("action"));
            actor = row.getString("username");
            note = row.getString("note");
            recordedAt = row.getLong("recorded_ms");
        }
    }

    public static class AlarmDetail {
        public final Alarm alarm;
        public final List<AlarmRecord> records;
        @Schema(nullable = true) public final String faultTicketId;

        AlarmDetail(Alarm alarm, List<AlarmRecord> records, String faultTicketId) {
            this.alarm = alarm;
            this.records = records;
            this.faultTicketId = faultTicketId;
        }
    }

    void observe(long device, boolean wasMarkedOnline, boolean online, Map<String, GunState> guns, long now) {
        if (!online) {
            if (wasMarkedOnline) offline(device, Source.DEVICE_REPORT, now);
            return;
        }
        Map<String, Long> active = db.query("SELECT id,gun_no FROM device_alarm WHERE device_id=? AND active_slot=1"
                        + " AND order_no IS NULL",
                rows -> {
                    Map<String, Long> byGun = new HashMap<>();
                    while (rows.next()) byGun.put(rows.getString("gun_no"), rows.getLong("id"));
                    return byGun;
                }, device);
        recover(active.get(""), now);
        guns.forEach((gun, state) -> {
            Long alarm = active.get(gun);
            if (state == GunState.FAULT && alarm == null) raise(device, Kind.GUN_FAULT, gun, Source.DEVICE_REPORT, now);
            else if (state == GunState.IDLE || state == GunState.CHARGING) recover(alarm, now);
        });
    }

    void offline(long device, Source source, long now) {
        List<Long> active = db.queryForList("SELECT id FROM device_alarm WHERE device_id=? AND kind='OFFLINE' AND gun_no='' AND active_slot=1",
                Long.class, device);
        if (active.isEmpty()) raise(device, Kind.OFFLINE, "", source, now);
    }

    private void raise(long device, Kind kind, String gun, Source source, long now) {
        db.update("INSERT INTO device_alarm(device_id,kind,gun_no,source,opened_ms) VALUES(?,?,?,?,?)",
                device, kind.name(), gun, source.name(), now);
    }

    private void recover(Long alarm, long now) {
        if (alarm != null) db.update("UPDATE device_alarm SET active_slot=NULL,recovered_ms=GREATEST(opened_ms,?) WHERE id=?", now, alarm);
    }

    void confirmAbnormal(long device, Kind kind, StartReceipt receipt, long now) {
        db.update("INSERT INTO device_alarm(device_id,kind,gun_no,source,opened_ms,order_no,session_id,command_key,verification)"
                        + " VALUES(?,?,?,'DEVICE_REPORT',?,?,?,?,'CONFIRMED')",
                device, kind.name(), receipt.gunNo, now, receipt.orderNo.toString(),
                receipt.sessionId.toString(), receipt.commandId.toString());
    }

    void verifyTimeout(long device, StartReceipt receipt, Verification outcome, long now) {
        String expiry = outcome == Verification.ENDED ? "kind IN ('START_TIMEOUT','STOP_TIMEOUT')"
                : "kind='START_TIMEOUT' AND command_key=?";
        List<Object> params = new ArrayList<>();
        params.add(outcome.name());
        params.add(now);
        params.add(device);
        params.add(receipt.gunNo);
        params.add(receipt.orderNo.toString());
        params.add(receipt.sessionId.toString());
        if (outcome != Verification.ENDED) params.add(receipt.commandId.toString());
        db.update("UPDATE device_alarm SET verification=?,active_slot=NULL,recovered_ms=GREATEST(opened_ms,?)"
                + " WHERE device_id=? AND gun_no=? AND order_no=? AND session_id=? AND active_slot=1 AND " + expiry,
                params.toArray());
    }

    @Transactional(readOnly = true)
    public AlarmPage list(long actor, long station, Long before, int size, Kind kind, Workflow state) {
        AdminStation scope = stations.equipmentStation(actor, station, false);
        StringBuilder query = new StringBuilder(SELECT);
        List<Object> args = new ArrayList<>();
        args.add(station);
        if (before != null) {
            query.append(" AND a.id<?");
            args.add(before);
        }
        if (kind != null) {
            query.append(" AND a.kind=?");
            args.add(kind.name());
        }
        if (state != null) {
            query.append(" AND a.state=?");
            args.add(state.name());
        }
        args.add(size + 1);
        List<Alarm> rows = db.query(query.append(" ORDER BY a.id DESC LIMIT ?").toString(),
                (row, index) -> new Alarm(row), args.toArray());
        return new AlarmPage(scope.getName(), rows, size);
    }

    @Transactional(readOnly = true)
    public AlarmDetail detail(long actor, long station, long alarm) {
        stations.equipmentStation(actor, station, false);
        return loadDetail(station, alarm);
    }

    private AlarmDetail loadDetail(long station, long alarm) {
        List<Alarm> rows = db.query(SELECT + " AND a.id=?", (row, index) -> new Alarm(row), station, alarm);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        List<String> tickets = db.queryForList("SELECT id FROM station_fault_ticket WHERE station_id=? AND alarm_id=?",
                String.class, station, alarm);
        return new AlarmDetail(rows.get(0), db.query("SELECT r.action,r.note,r.recorded_ms,u.username FROM device_alarm_record r"
                + " JOIN sys_admin u ON u.id=r.admin_id WHERE r.alarm_id=? ORDER BY r.id",
                (row, index) -> new AlarmRecord(row), alarm), tickets.isEmpty() ? null : tickets.get(0));
    }

    @Transactional
    public AlarmDetail act(long actor, long station, long alarm, AlarmAction request) {
        stations.equipmentStation(actor, station, true);
        List<String> rows = db.queryForList("SELECT state FROM device_alarm WHERE id=? AND device_id IN"
                + " (SELECT id FROM charge_device WHERE station_id=?) FOR UPDATE", String.class, alarm, station);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        Workflow current = Workflow.valueOf(rows.get(0));
        if (current == Workflow.CLOSED || (request.action == Action.PROCESS && current != Workflow.OPEN))
            throw new AdminProblem(HttpStatus.CONFLICT, "ALARM_STATE_CHANGED", "告警处理状态已变化，请刷新后重试");
        Workflow next = request.action == Action.PROCESS ? Workflow.PROCESSING : Workflow.CLOSED;
        db.update("UPDATE device_alarm SET state=? WHERE id=?", next.name(), alarm);
        db.update("INSERT INTO device_alarm_record(alarm_id,admin_id,action,note,recorded_ms) VALUES(?,?,?,?,?)",
                alarm, actor, request.action.name(), request.note.trim(), clock.millis());
        return loadDetail(station, alarm);
    }
}
