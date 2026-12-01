package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationOperations {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String STATION_ORDERS = " FROM charge_order o WHERE o.station_id=?";
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;

    StationOperations(JdbcTemplate db, AdminStationService stations, OperatorService operators) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    public static class OperationsFigures {
        @Schema(description = "按创建日计数，包含待启动和已取消订单")
        public long createdOrders;
        @Schema(description = "已出账且有会话结束时间，按结束日计数")
        public long billedOrders;
        @Schema(description = "按告警发生日计数，不受恢复或处理状态影响")
        public long alarms;
        @Schema(description = "告警数的子集：枪故障与故障停充记录数，不等于故障设备数")
        public long faultAlarms;
        BigDecimal energy = BigDecimal.ZERO.setScale(3);
        BigDecimal paid = BigDecimal.ZERO.setScale(2);
        BigDecimal refunded = BigDecimal.ZERO.setScale(2);

        @Schema(description = "已出账电量，整笔归属会话结束日，单位 kWh")
        public String getEnergyKwh() { return energy.toPlainString(); }

        @Schema(description = "按本地入账日统计的充电实收，单位元，不含会员流水")
        public String getPaidAmount() { return paid.toPlainString(); }

        @Schema(description = "按本地入账日统计的成功充电退款，单位元")
        public String getRefundedAmount() { return refunded.toPlainString(); }

        @Schema(description = "本地实收减成功退款，单位元，可能为负")
        public String getNetAmount() { return paid.subtract(refunded).toPlainString(); }

        void add(OperationsFigures day) {
            createdOrders += day.createdOrders;
            billedOrders += day.billedOrders;
            alarms += day.alarms;
            faultAlarms += day.faultAlarms;
            energy = energy.add(day.energy);
            paid = paid.add(day.paid);
            refunded = refunded.add(day.refunded);
        }
    }

    public static class OperationsDay extends OperationsFigures {
        public final LocalDate day;

        OperationsDay(LocalDate day) { this.day = day; }
    }

    public static class StationOperationsReport {
        public final String stationId, stationName;
        public final LocalDate from, to;
        public final OperationsFigures total = new OperationsFigures();
        public final List<OperationsDay> days = new ArrayList<>();

        StationOperationsReport(AdminStation station, LocalDate from, LocalDate to) {
            stationId = Long.toString(station.getId());
            stationName = station.getName();
            this.from = from;
            this.to = to;
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new OperationsDay(day));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StationOperationsReport report(long actor, long stationId, LocalDate from, LocalDate to) {
        return summarize(stations.equipmentStation(actor, stationId, false), from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long stationId, LocalDate from, LocalDate to) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        byte[] workbook = StationOperationsWorkbook.write(summarize(station, from, to));
        operators.audit(actor, station.tenantId, stationId, "STATION_OPERATIONS_EXPORT", null, from + " ~ " + to);
        return workbook;
    }

    private StationOperationsReport summarize(AdminStation station, LocalDate from, LocalDate to) {
        long span = ChronoUnit.DAYS.between(from, to);
        if (span < 0 || span >= 31 || from.getYear() < 1 || to.getYear() > 9999) throw new AdminProblem(HttpStatus.BAD_REQUEST,
                "INVALID_OPERATIONS_RANGE", "请选择有效的日期范围，最多 31 天（含起止日）");
        StationOperationsReport report = new StationOperationsReport(station, from, to);
        long stationId = station.getId();
        aggregate(report, "o.created_ms", "COUNT(*)", STATION_ORDERS,
                Collections.singletonList(stationId), (day, row) -> day.createdOrders = row.getLong(2));
        aggregate(report, "o.ended_ms", "COUNT(*),SUM(b.energy_kwh)",
                " FROM charge_order o JOIN charge_bill b ON b.order_no=o.order_no WHERE o.station_id=?",
                Collections.singletonList(stationId), (day, row) -> {
                    day.billedOrders = row.getLong(2);
                    day.energy = row.getBigDecimal(3);
                });
        List<Long> ledgerScope = new ArrayList<>();
        ledgerScope.add(station.tenantId);
        ledgerScope.add(stationId);
        aggregate(report, "p.recorded_ms", "SUM(p.amount)",
                " FROM payment_record p JOIN charge_order o ON o.order_no=p.order_no AND o.tenant_id=p.tenant_id"
                        + " WHERE p.tenant_id=? AND o.station_id=?",
                ledgerScope, (day, row) -> day.paid = row.getBigDecimal(2));
        aggregate(report, "r.recorded_ms", "SUM(r.amount)",
                " FROM refund_record r JOIN refund_order f ON f.refund_no=r.refund_no AND f.tenant_id=r.tenant_id"
                        + " JOIN charge_order o ON o.order_no=f.order_no AND o.tenant_id=f.tenant_id"
                        + " WHERE r.tenant_id=? AND o.station_id=?",
                ledgerScope, (day, row) -> day.refunded = row.getBigDecimal(2));
        aggregate(report, "a.opened_ms", "COUNT(*),SUM(CASE WHEN a.kind IN ('GUN_FAULT','CHARGE_FAULT') THEN 1 ELSE 0 END)",
                " FROM charge_device d JOIN device_alarm a ON a.device_id=d.id WHERE d.station_id=?",
                Collections.singletonList(stationId), (day, row) -> {
                    day.alarms = row.getLong(2);
                    day.faultAlarms = row.getLong(3);
                });
        report.days.forEach(report.total::add);
        return report;
    }

    private void aggregate(StationOperationsReport report, String timestamp, String measures, String source,
            List<Long> scope, DailyValues values) {
        List<Object> params = new ArrayList<>();
        StringBuilder bucket = new StringBuilder();
        int last = report.days.size() - 1;
        if (last == 0) {
            bucket.append('0');
        } else {
            bucket.append("CASE");
            for (int index = 0; index < last; index++) {
                bucket.append(" WHEN ").append(timestamp).append("<? THEN ").append(index);
                params.add(midnight(report.days.get(index + 1).day));
            }
            bucket.append(" ELSE ").append(last).append(" END");
        }
        params.addAll(scope);
        params.add(midnight(report.from));
        params.add(midnight(report.to.plusDays(1)));
        db.query("SELECT " + bucket + " AS day_slot," + measures + source
                        + " AND " + timestamp + ">=? AND " + timestamp + "<? GROUP BY day_slot",
                row -> { values.read(report.days.get(row.getInt(1)), row); }, params.toArray());
    }

    private static long midnight(LocalDate date) { return date.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }

    @FunctionalInterface
    private interface DailyValues { void read(OperationsDay day, ResultSet row) throws SQLException; }
}
