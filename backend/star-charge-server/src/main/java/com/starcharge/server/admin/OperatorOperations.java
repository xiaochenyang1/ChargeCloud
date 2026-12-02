package com.starcharge.server.admin;

import com.starcharge.server.admin.StationOperations.OperationsFigures;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorOperations {
    private final JdbcTemplate db;
    private final StationOperations stations;
    private final OperatorService operators;

    OperatorOperations(JdbcTemplate db, StationOperations stations, OperatorService operators) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    public enum RankingMetric {
        NET_AMOUNT("净收款", figures -> figures.paid.subtract(figures.refunded)),
        PAID_AMOUNT("本地实收", figures -> figures.paid),
        ENERGY_KWH("已出账电量", figures -> figures.energy),
        CREATED_ORDERS("创建订单数", figures -> BigDecimal.valueOf(figures.createdOrders)),
        ALARMS("新发告警数", figures -> BigDecimal.valueOf(figures.alarms));

        final String label;
        final Function<OperationsFigures, BigDecimal> value;

        RankingMetric(String label, Function<OperationsFigures, BigDecimal> value) {
            this.label = label;
            this.value = value;
        }
    }

    public static class RankedStation extends OperationsFigures {
        private final long id;
        public final String stationId, stationName;
        public int rank;

        RankedStation(long id, String name) {
            this.id = id;
            stationId = Long.toString(id);
            stationName = name;
        }
    }

    public static class OperatorOperationsReport {
        public final String tenantId, operatorName;
        public final LocalDate from, to;
        public final RankingMetric metric;
        public final int limit;
        @Schema(description = "本运营商全部站点数，包含零活动和未发布站点")
        public final int stationCount;
        @Schema(description = "本运营商所有站点的区间总计，不受排行条数限制")
        public final OperationsFigures total = new OperationsFigures();
        public final List<RankedStation> ranking;

        OperatorOperationsReport(long tenant, String name, LocalDate from, LocalDate to, RankingMetric metric,
                int limit, List<RankedStation> rows) {
            tenantId = Long.toString(tenant);
            operatorName = name;
            this.from = from;
            this.to = to;
            this.metric = metric;
            this.limit = limit;
            stationCount = rows.size();
            rows.forEach(total::add);
            ranking = rank(rows, metric, limit);
        }
    }

    static List<RankedStation> rank(List<RankedStation> rows, RankingMetric metric, int limit) {
        rows.sort(Comparator.<RankedStation, BigDecimal>comparing(metric.value::apply).reversed()
                .thenComparingLong(row -> row.id));
        List<RankedStation> ranking = new ArrayList<>(rows.subList(0, Math.min(limit, rows.size())));
        for (int index = 0; index < ranking.size(); index++) ranking.get(index).rank = index + 1;
        return ranking;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperatorOperationsReport report(long actor, long tenant, LocalDate from, LocalDate to, RankingMetric metric, int limit) {
        return summarize(actor, tenant, from, to, metric, limit);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long tenant, LocalDate from, LocalDate to, RankingMetric metric, int limit) {
        byte[] data = OperatorOperationsWorkbook.write(summarize(actor, tenant, from, to, metric, limit));
        operators.audit(actor, tenant, null, "OPERATOR_OPERATIONS_EXPORT", null,
                from + " ~ " + to + " / " + metric.name() + " / " + limit);
        return data;
    }

    private OperatorOperationsReport summarize(long actor, long tenant, LocalDate from, LocalDate to, RankingMetric metric, int limit) {
        String operator = operators.managedName(actor, tenant, false);
        StationOperations.validateRange(from, to);
        Map<Long, RankedStation> rows = new LinkedHashMap<>();
        db.query("SELECT id,name FROM charge_station WHERE tenant_id=?", result -> {
            long id = result.getLong("id");
            rows.put(id, new RankedStation(id, result.getString("name")));
        }, tenant);
        stations.collectStations(tenant, from, to, rows);
        return new OperatorOperationsReport(tenant, operator, from, to, metric, limit, new ArrayList<>(rows.values()));
    }
}
