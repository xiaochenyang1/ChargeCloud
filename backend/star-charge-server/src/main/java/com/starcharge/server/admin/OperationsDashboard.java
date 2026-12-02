package com.starcharge.server.admin;

import com.starcharge.server.admin.OperatorOperations.RankedStation;
import com.starcharge.server.admin.OperatorOperations.RankingMetric;
import com.starcharge.server.admin.StationOperations.OperationsDay;
import com.starcharge.server.admin.StationOperations.OperationsFigures;
import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperationsDashboard {
    private static final String GRANT = AdminStationService.equipmentGrant("?");
    private static final int RANK_LIMIT = 10;
    private final JdbcTemplate db;
    private final StationOperations operations;

    OperationsDashboard(JdbcTemplate db, StationOperations operations) {
        this.db = db;
        this.operations = operations;
    }

    public static class EquipmentSnapshot {
        @Schema(description = "登记设备总数")
        public final long devices;
        @Schema(description = "心跳仍有效且报告在线的设备数")
        public final long online;
        @Schema(description = "未满足在线条件的设备数")
        public final long offline;
        @Schema(description = "开启维护的设备数，可同时为在线或离线")
        public final long maintenance;

        EquipmentSnapshot(long devices, long online, long maintenance) {
            this.devices = devices;
            this.online = online;
            this.offline = devices - online;
            this.maintenance = maintenance;
        }
    }

    public static class OperationsOverview {
        public final LocalDate from, to;
        @Schema(description = "获授权站点数，含未发布及零活动站点")
        public final int stationCount;
        public final OperationsFigures total = new OperationsFigures();
        public final List<OperationsDay> days;
        @Schema(description = "净收款降序、同额按站点编号升序，仅前十名")
        public final List<RankedStation> ranking;
        @Schema(description = "查询时的设备概况，不受历史日期范围影响")
        public final EquipmentSnapshot equipment;

        OperationsOverview(LocalDate from, LocalDate to, int stationCount, List<OperationsDay> days,
                List<RankedStation> ranking, EquipmentSnapshot equipment) {
            this.from = from;
            this.to = to;
            this.stationCount = stationCount;
            this.days = days;
            this.ranking = ranking;
            this.equipment = equipment;
            days.forEach(total::add);
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperationsOverview overview(long actor, LocalDate from, LocalDate to) {
        StationOperations.validateRange(from, to);
        Map<Long, RankedStation> stations = new LinkedHashMap<>();
        db.query("SELECT s.id,s.name FROM charge_station s WHERE " + GRANT, row -> {
            long id = row.getLong(1);
            stations.put(id, new RankedStation(id, row.getString(2)));
        }, actor);
        List<OperationsDay> days = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new OperationsDay(day));
        EquipmentSnapshot equipment = new EquipmentSnapshot(0, 0, 0);
        if (!stations.isEmpty()) {
            operations.collectAuthorized(actor, from, to, days, stations);
            equipment = db.queryForObject("SELECT COUNT(*),COUNT(CASE WHEN " + EquipmentRegistry.ONLINE
                            + " THEN 1 END),COUNT(CASE WHEN d.maintenance_enabled=TRUE THEN 1 END)"
                            + " FROM charge_device d JOIN charge_station s ON s.id=d.station_id AND s.tenant_id=d.tenant_id"
                            + " WHERE " + GRANT,
                    (row, index) -> new EquipmentSnapshot(row.getLong(1), row.getLong(2), row.getLong(3)), actor);
        }
        List<RankedStation> ranking = OperatorOperations.rank(new ArrayList<>(stations.values()), RankingMetric.NET_AMOUNT, RANK_LIMIT);
        return new OperationsOverview(from, to, stations.size(), days, ranking, equipment);
    }
}
