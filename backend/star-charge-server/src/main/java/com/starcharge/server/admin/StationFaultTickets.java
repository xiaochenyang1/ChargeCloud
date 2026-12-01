package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.NotNull;
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Positive;
import javax.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationFaultTickets {
    private static final String ID_PATTERN = "[1-9][0-9]{0,18}";
    private static final String TICKETS = "SELECT f.*,a.kind AS alarm_kind,a.gun_no,a.order_no,"
            + " d.device_code,d.name AS device_name,assignee.username AS assignee FROM station_fault_ticket f"
            + " JOIN device_alarm a ON a.id=f.alarm_id JOIN charge_device d ON d.id=a.device_id AND d.station_id=f.station_id"
            + " LEFT JOIN sys_admin assignee ON assignee.id=f.assignee_id WHERE f.station_id=?";
    private static final String CANDIDATES = " FROM charge_station s JOIN sys_admin_tenant membership ON membership.tenant_id=s.tenant_id"
            + " JOIN sys_admin candidate ON candidate.id=membership.admin_id WHERE s.id=? AND "
            + AdminStationService.equipmentGrant("candidate.id");

    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final Clock clock;

    StationFaultTickets(JdbcTemplate db, AdminStationService stations, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.clock = clock;
    }

    public enum State { OPEN, ASSIGNED, AWAITING_ACCEPTANCE, ACCEPTED }
    public enum TicketAction {
        ASSIGN(State.ASSIGNED), SUBMIT(State.AWAITING_ACCEPTANCE), RETURN(State.ASSIGNED), ACCEPT(State.ACCEPTED);

        final State next;

        TicketAction(State next) { this.next = next; }
    }

    public static class NewFaultTicket {
        @NotNull @Pattern(regexp = ID_PATTERN) public String alarmId;
        @NotBlank @Size(max = 500) public String note;
    }

    public static class FaultTicketAction {
        @NotNull public TicketAction action;
        @NotNull @Positive public Integer expectedRevision;
        @Schema(nullable = true, description = "仅 ASSIGN 时必填；从详情返回的候选处理人中选择")
        @Pattern(regexp = ID_PATTERN) public String assigneeId;
        @NotBlank @Size(max = 500) public String note;
    }

    public static class FaultTicket {
        public final String id, alarmId, deviceCode, deviceName;
        @Schema(nullable = true) public final String gunNo;
        @Schema(nullable = true) public final String orderNo;
        @Schema(nullable = true) public final String assigneeId;
        @Schema(nullable = true) public final String assignee;
        public final DeviceAlarms.Kind alarmKind;
        public final State state;
        public final int revision;
        public final long createdAt, updatedAt;

        FaultTicket(ResultSet row) throws SQLException {
            id = row.getString("id");
            alarmId = row.getString("alarm_id");
            deviceCode = row.getString("device_code");
            deviceName = row.getString("device_name");
            alarmKind = DeviceAlarms.Kind.valueOf(row.getString("alarm_kind"));
            gunNo = alarmKind == DeviceAlarms.Kind.OFFLINE ? null : row.getString("gun_no");
            orderNo = row.getString("order_no");
            assigneeId = row.getString("assignee_id");
            assignee = row.getString("assignee");
            state = State.valueOf(row.getString("state"));
            revision = row.getInt("revision");
            createdAt = row.getLong("created_ms");
            updatedAt = row.getLong("updated_ms");
        }
    }

    public static class FaultTicketPage {
        public final String stationName;
        public final List<FaultTicket> items;
        @Schema(nullable = true) public final String nextBeforeId;

        FaultTicketPage(String stationName, List<FaultTicket> rows, int size) {
            this.stationName = stationName;
            items = rows.size() > size ? rows.subList(0, size) : rows;
            nextBeforeId = rows.size() > size ? items.get(size - 1).id : null;
        }
    }

    public static class FaultTicketRecord {
        @Schema(allowableValues = {"CREATE", "ASSIGN", "SUBMIT", "RETURN", "ACCEPT"})
        public final String action;
        public final String actor, note;
        @Schema(nullable = true) public final String assignee;
        public final int revision;
        public final long recordedAt;

        FaultTicketRecord(ResultSet row) throws SQLException {
            action = row.getString("action");
            actor = row.getString("actor");
            note = row.getString("note");
            assignee = row.getString("assignee");
            revision = row.getInt("revision");
            recordedAt = row.getLong("recorded_ms");
        }
    }

    public static class FaultTicketAssignee {
        public final String id, username;

        FaultTicketAssignee(String id, String username) {
            this.id = id;
            this.username = username;
        }
    }

    public static class FaultTicketDetail {
        public final FaultTicket ticket;
        public final List<FaultTicketRecord> records;
        public final List<TicketAction> availableActions;
        public final List<FaultTicketAssignee> assignees;

        FaultTicketDetail(FaultTicket ticket, List<FaultTicketRecord> records,
                List<TicketAction> availableActions, List<FaultTicketAssignee> assignees) {
            this.ticket = ticket;
            this.records = records;
            this.availableActions = availableActions;
            this.assignees = assignees;
        }
    }

    @Transactional(readOnly = true)
    public FaultTicketPage list(long actor, long station, Long before, int size, State state) {
        AdminStation scope = stations.equipmentStation(actor, station, false);
        List<Object> args = new ArrayList<>();
        args.add(station);
        if (before != null) args.add(before);
        if (state != null) args.add(state.name());
        args.add(size + 1);
        List<FaultTicket> rows = db.query(TICKETS + (before == null ? "" : " AND f.id<?")
                        + (state == null ? "" : " AND f.state=?") + " ORDER BY f.id DESC LIMIT ?",
                (row, index) -> new FaultTicket(row), args.toArray());
        return new FaultTicketPage(scope.getName(), rows, size);
    }

    @Transactional(readOnly = true)
    public FaultTicketDetail detail(long actor, long station, long id) {
        stations.equipmentStation(actor, station, false);
        return detailOf(actor, station, find(station, id));
    }

    @Transactional
    public FaultTicketDetail create(long actor, long station, NewFaultTicket request) {
        stations.equipmentStation(actor, station, true);
        long alarmId = parseId(request.alarmId);
        List<FaultTicket> existing = byAlarm(station, alarmId);
        if (!existing.isEmpty()) return detailOf(actor, station, existing.get(0));
        if (db.queryForObject("SELECT COUNT(*) FROM device_alarm a JOIN charge_device d ON d.id=a.device_id"
                + " WHERE d.station_id=? AND a.id=?", Integer.class, station, alarmId) == 0)
            throw AdminProblem.notFound();
        long now = clock.millis();
        db.update("INSERT INTO station_fault_ticket(station_id,alarm_id,state,revision,created_ms,updated_ms)"
                + " VALUES(?,?,'OPEN',1,?,?)", station, alarmId, now, now);
        FaultTicket ticket = byAlarm(station, alarmId).get(0);
        record(Long.parseLong(ticket.id), 1, actor, "CREATE", null, request.note, now);
        return detailOf(actor, station, ticket);
    }

    @Transactional
    public FaultTicketDetail act(long actor, long station, long id, FaultTicketAction request) {
        stations.equipmentStation(actor, station, true);
        FaultTicket ticket = find(station, id);
        if (ticket.revision != request.expectedRevision) throw conflict();
        if (!actions(actor, ticket).contains(request.action)) {
            if (ticket.state == State.ASSIGNED && request.action == TicketAction.SUBMIT)
                throw new AdminProblem(HttpStatus.FORBIDDEN, "TICKET_ASSIGNEE_REQUIRED", "仅当前处理人可以提交验收");
            throw conflict();
        }
        Long assigneeId = ticket.assigneeId == null ? null : Long.valueOf(ticket.assigneeId);
        if (request.action == TicketAction.ASSIGN) {
            if (request.assigneeId == null) throw invalid("请选择处理人");
            long selected = parseId(request.assigneeId);
            if (db.queryForObject("SELECT COUNT(*)" + CANDIDATES + " AND candidate.id=?", Integer.class, station, selected) == 0)
                throw AdminProblem.notFound();
            if (assigneeId != null && assigneeId == selected) throw conflict();
            assigneeId = selected;
        } else if (request.assigneeId != null) {
            throw invalid("仅分派操作可以指定处理人");
        }
        int revision = ticket.revision + 1;
        long now = Math.max(clock.millis(), ticket.updatedAt);
        db.update("UPDATE station_fault_ticket SET state=?,assignee_id=?,revision=?,updated_ms=? WHERE station_id=? AND id=?",
                request.action.next.name(), assigneeId, revision, now, station, id);
        record(id, revision, actor, request.action.name(), request.action == TicketAction.ASSIGN ? assigneeId : null,
                request.note, now);
        return detailOf(actor, station, find(station, id));
    }

    private List<FaultTicket> byAlarm(long station, long alarm) {
        return db.query(TICKETS + " AND f.alarm_id=?", (row, index) -> new FaultTicket(row), station, alarm);
    }

    private FaultTicket find(long station, long id) {
        List<FaultTicket> rows = db.query(TICKETS + " AND f.id=?", (row, index) -> new FaultTicket(row), station, id);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        return rows.get(0);
    }

    private FaultTicketDetail detailOf(long actor, long station, FaultTicket ticket) {
        List<TicketAction> available = actions(actor, ticket);
        List<FaultTicketAssignee> assignees = available.contains(TicketAction.ASSIGN)
                ? db.query("SELECT candidate.id,candidate.username" + CANDIDATES + " ORDER BY candidate.username",
                        (row, index) -> new FaultTicketAssignee(row.getString("id"), row.getString("username")), station)
                : Collections.emptyList();
        List<FaultTicketRecord> records = db.query("SELECT r.*,actor.username AS actor, assignee.username AS assignee"
                        + " FROM station_fault_ticket_record r JOIN sys_admin actor ON actor.id=r.actor_id"
                        + " LEFT JOIN sys_admin assignee ON assignee.id=r.assignee_id WHERE r.ticket_id=? ORDER BY r.revision",
                (row, index) -> new FaultTicketRecord(row), Long.parseLong(ticket.id));
        return new FaultTicketDetail(ticket, records, available, assignees);
    }

    private static List<TicketAction> actions(long actor, FaultTicket ticket) {
        switch (ticket.state) {
            case OPEN:
                return Collections.singletonList(TicketAction.ASSIGN);
            case ASSIGNED:
                return Long.toString(actor).equals(ticket.assigneeId)
                        ? Arrays.asList(TicketAction.ASSIGN, TicketAction.SUBMIT)
                        : Collections.singletonList(TicketAction.ASSIGN);
            case AWAITING_ACCEPTANCE:
                return Arrays.asList(TicketAction.ACCEPT, TicketAction.RETURN);
            default:
                return Collections.emptyList();
        }
    }

    private void record(long id, int revision, long actor, String action, Long assignee, String note, long now) {
        db.update("INSERT INTO station_fault_ticket_record(ticket_id,revision,actor_id,action,assignee_id,note,recorded_ms)"
                + " VALUES(?,?,?,?,?,?,?)", id, revision, actor, action, assignee, note.trim(), now);
    }

    private static long parseId(String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException invalid) {
            throw invalid("编号超出有效范围");
        }
    }

    private static AdminProblem invalid(String message) {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_FAULT_TICKET", message);
    }

    private static AdminProblem conflict() {
        return new AdminProblem(HttpStatus.CONFLICT, "FAULT_TICKET_STATE_CHANGED", "工单状态已变化或操作不适用，请刷新后重试");
    }
}
