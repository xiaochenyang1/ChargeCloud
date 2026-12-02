package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationOperations {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String ORDER_STATION = "o.station_id", ORDER_TENANT = "o.tenant_id";
    private static final String ORDERS = " FROM charge_order o";
    private static final Metric[] METRICS = {
        new Metric("o.created_ms", "COUNT(*)", ORDERS, ORDER_STATION, ORDER_TENANT,
                (figures, row) -> figures.createdOrders = row.getLong(2)),
        new Metric("o.ended_ms", "COUNT(*),SUM(b.energy_kwh)", ORDERS + " JOIN charge_bill b ON b.order_no=o.order_no",
                ORDER_STATION, ORDER_TENANT, (figures, row) -> {
                    figures.billedOrders = row.getLong(2);
                    figures.energy = row.getBigDecimal(3);
                }),
        new Metric("p.recorded_ms", "SUM(p.amount)",
                " FROM payment_record p JOIN charge_order o ON o.order_no=p.order_no AND o.tenant_id=p.tenant_id",
                ORDER_STATION, "p.tenant_id", (figures, row) -> figures.paid = row.getBigDecimal(2)),
        new Metric("r.recorded_ms", "SUM(r.amount)",
                " FROM refund_record r JOIN refund_order f ON f.refund_no=r.refund_no AND f.tenant_id=r.tenant_id"
                        + " JOIN charge_order o ON o.order_no=f.order_no AND o.tenant_id=f.tenant_id",
                ORDER_STATION, "r.tenant_id", (figures, row) -> figures.refunded = row.getBigDecimal(2)),
        new Metric("a.opened_ms", "COUNT(*),SUM(CASE WHEN a.kind IN ('GUN_FAULT','CHARGE_FAULT') THEN 1 ELSE 0 END)",
                " FROM charge_device d JOIN device_alarm a ON a.device_id=d.id",
                "d.station_id", "d.tenant_id", (figures, row) -> {
                    figures.alarms = row.getLong(2);
                    figures.faultAlarms = row.getLong(3);
                })
    };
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
        validateRange(from, to);
        StationOperationsReport report = new StationOperationsReport(station, from, to);
        for (Metric metric : METRICS) {
            collectDays(metric, from, to, metric.tenant + "=? AND " + metric.station + "=?",
                    Arrays.asList(station.tenantId, station.getId()), report.days);
        }
        report.days.forEach(report.total::add);
        return report;
    }

    static void validateRange(LocalDate from, LocalDate to) {
        long span = ChronoUnit.DAYS.between(from, to);
        if (span < 0 || span >= 31 || from.getYear() < 1 || to.getYear() > 9999) throw new AdminProblem(HttpStatus.BAD_REQUEST,
                "INVALID_OPERATIONS_RANGE", "请选择有效的日期范围，最多 31 天（含起止日）");
    }

    void collectStations(long tenant, LocalDate from, LocalDate to, Map<Long, ? extends OperationsFigures> figures) {
        if (figures.isEmpty()) return;
        for (Metric metric : METRICS) {
            collect(metric, metric.station, Collections.emptyList(), metric.tenant + "=?",
                    Collections.singletonList(tenant), from, to, figures::get);
        }
    }

    void collectAuthorized(long actor, LocalDate from, LocalDate to, List<OperationsDay> days,
            Map<Long, ? extends OperationsFigures> stations) {
        for (Metric metric : METRICS) {
            String scope = "EXISTS (SELECT 1 FROM charge_station s WHERE s.id=" + metric.station
                    + " AND s.tenant_id=" + metric.tenant + " AND " + AdminStationService.equipmentGrant("?") + ")";
            List<Object> params = Collections.singletonList(actor);
            collectDays(metric, from, to, scope, params, days);
            collect(metric, metric.station, Collections.emptyList(), scope, params, from, to, stations::get);
        }
    }

    private void collectDays(Metric metric, LocalDate from, LocalDate to, String scope, List<Object> scopeParams,
            List<OperationsDay> days) {
        List<Object> params = new ArrayList<>();
        StringBuilder bucket = new StringBuilder();
        int last = days.size() - 1;
        if (last == 0) {
            bucket.append('0');
        } else {
            bucket.append("CASE");
            for (int index = 0; index < last; index++) {
                bucket.append(" WHEN ").append(metric.timestamp).append("<? THEN ").append(index);
                params.add(midnight(days.get(index + 1).day));
            }
            bucket.append(" ELSE ").append(last).append(" END");
        }
        collect(metric, bucket.toString(), params, scope, scopeParams, from, to, key -> days.get((int) key));
    }

    private void collect(Metric metric, String bucket, List<Object> bucketParams, String scope, List<Object> scopeParams,
            LocalDate from, LocalDate to, LongFunction<OperationsFigures> target) {
        List<Object> params = new ArrayList<>(bucketParams);
        params.addAll(scopeParams);
        params.add(midnight(from));
        params.add(midnight(to.plusDays(1)));
        db.query("SELECT " + bucket + " AS metric_bucket," + metric.measures + metric.source + " WHERE " + scope
                        + " AND " + metric.timestamp + ">=? AND " + metric.timestamp + "<? GROUP BY metric_bucket",
                row -> { metric.read.read(target.apply(row.getLong(1)), row); }, params.toArray());
    }

    private static long midnight(LocalDate date) { return date.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }

    private static class Metric {
        final String timestamp, measures, source, station, tenant;
        final MetricReader read;

        Metric(String timestamp, String measures, String source, String station, String tenant, MetricReader read) {
            this.timestamp = timestamp;
            this.measures = measures;
            this.source = source;
            this.station = station;
            this.tenant = tenant;
            this.read = read;
        }
    }

    @FunctionalInterface
    private interface MetricReader { void read(OperationsFigures figures, ResultSet row) throws SQLException; }
}
