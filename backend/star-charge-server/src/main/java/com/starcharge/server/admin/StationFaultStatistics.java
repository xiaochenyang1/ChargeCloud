package com.starcharge.server.admin;

import com.starcharge.server.admin.DeviceAlarms.Kind;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationFaultStatistics {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    static final String BASIS = "按北京时间分别统计告警发生、设备或枪恢复、启停超时核实和工单验收。"
            + "恢复、核实或验收可以对应区间前发生的告警。人工关闭告警不等于设备恢复；工单验收不等于设备恢复。";
    private static final String ALARMS = " FROM charge_device d JOIN device_alarm a ON a.device_id=d.id";
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;

    StationFaultStatistics(JdbcTemplate db, AdminStationService stations, OperatorService operators) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    public static class FaultFigures {
        @Schema(description = "按发生日计数的告警事件数，不按设备去重")
        public long openedAlarms;
        @Schema(description = "按恢复证据记录日统计设备离线、充电枪故障的恢复数")
        public long recoveredAlarms;
        @Schema(description = "按核实证据记录日统计已核实的启停超时告警数，不代表设备恢复")
        public long verifiedTimeouts;
        @Schema(description = "按验收日统计验收通过的工单数，归到关联告警的类型")
        public long acceptedTickets;

        void add(Event event, Kind kind, long count) {
            switch (event) {
                case OPENED: openedAlarms += count; break;
                case EVIDENCE:
                    if (kind == Kind.OFFLINE || kind == Kind.GUN_FAULT) recoveredAlarms += count;
                    else if (kind == Kind.START_TIMEOUT || kind == Kind.STOP_TIMEOUT) verifiedTimeouts += count;
                    break;
                case ACCEPTED: acceptedTickets += count; break;
            }
        }
    }

    public static class FaultKindFigures extends FaultFigures {
        public final Kind kind;

        FaultKindFigures(Kind kind) { this.kind = kind; }
    }

    public static class FaultStatisticsDay extends FaultFigures {
        public final LocalDate day;

        FaultStatisticsDay(LocalDate day) { this.day = day; }
    }

    public static class StationFaultReport {
        public final String stationId, stationName;
        public final LocalDate from, to;
        public final FaultFigures total = new FaultFigures();
        public final List<FaultKindFigures> kinds = new ArrayList<>();
        public final List<FaultStatisticsDay> days = new ArrayList<>();

        StationFaultReport(AdminStation station, LocalDate from, LocalDate to) {
            stationId = Long.toString(station.getId());
            stationName = station.getName();
            this.from = from;
            this.to = to;
            for (Kind kind : Kind.values()) kinds.add(new FaultKindFigures(kind));
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new FaultStatisticsDay(day));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StationFaultReport report(long actor, long stationId, LocalDate from, LocalDate to) {
        return summarize(stations.equipmentStation(actor, stationId, false), from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long stationId, LocalDate from, LocalDate to) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        byte[] file = StationFaultWorkbook.write(summarize(station, from, to));
        operators.audit(actor, station.tenantId, stationId, "STATION_FAULT_STATISTICS_EXPORT", null, from + " ~ " + to);
        return file;
    }

    private StationFaultReport summarize(AdminStation station, LocalDate from, LocalDate to) {
        StationOperations.validateRange(from, to);
        StationFaultReport report = new StationFaultReport(station, from, to);
        for (Event event : Event.values()) collect(report, station, event);
        return report;
    }

    private void collect(StationFaultReport report, AdminStation station, Event event) {
        String timestamp = event.timestamp;
        List<Object> parameters = new ArrayList<>();
        int last = report.days.size() - 1;
        StringBuilder bucket = new StringBuilder(last == 0 ? "0" : "CASE");
        for (int index = 0; index < last; index++) {
            bucket.append(" WHEN ").append(timestamp).append("<? THEN ").append(index);
            parameters.add(midnight(report.days.get(index + 1).day));
        }
        if (last > 0) bucket.append(" ELSE ").append(last).append(" END");
        parameters.add(station.tenantId);
        parameters.add(station.getId());
        parameters.add(midnight(report.from));
        parameters.add(midnight(report.to.plusDays(1)));

        db.query("SELECT " + bucket + " AS activity_day,a.kind,COUNT(*)" + ALARMS + event.joins
                + " WHERE d.tenant_id=? AND d.station_id=? AND " + timestamp + ">=? AND " + timestamp
                + "<? GROUP BY activity_day,a.kind", row -> {
            Kind kind = Kind.valueOf(row.getString(2));
            long count = row.getLong(3);
            report.total.add(event, kind, count);
            report.days.get(row.getInt(1)).add(event, kind, count);
            report.kinds.get(kind.ordinal()).add(event, kind, count);
        }, parameters.toArray());
    }

    private static long midnight(LocalDate day) { return day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }

    private enum Event {
        OPENED("a.opened_ms", ""),
        EVIDENCE("a.recovered_ms", ""),
        ACCEPTED("r.recorded_ms", " JOIN station_fault_ticket t ON t.alarm_id=a.id AND t.station_id=d.station_id"
                + " JOIN station_fault_ticket_record r ON r.ticket_id=t.id AND r.revision=t.revision AND r.action='ACCEPT'");

        final String timestamp, joins;

        Event(String timestamp, String joins) {
            this.timestamp = timestamp;
            this.joins = joins;
        }
    }
}
