package com.starcharge.server.admin;

import com.starcharge.server.station.StationPage;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminStationService {
    private static final String SELECT = "SELECT s.id, s.name, s.city, s.address, s.tenant_id, " +
            "s.station_code, s.published FROM charge_station s ";
    private static final String GRANTS = "EXISTS (SELECT 1 FROM sys_admin_role g " +
            "JOIN sys_role r ON r.id = g.role_id " +
            "JOIN operator_tenant t ON t.id = g.tenant_id " +
            "JOIN sys_admin a ON a.id = g.admin_id " +
            "WHERE g.admin_id = ? AND g.tenant_id = s.tenant_id AND t.enabled = TRUE AND a.enabled = TRUE AND ";
    private static final String CAN_PUBLISH = GRANTS + "r.role_code = 'OPERATOR_ADMIN')";
    private static final String CAN_READ = GRANTS + "(r.role_code = 'OPERATOR_ADMIN' OR " +
            "(r.role_code = 'STATION_MANAGER' AND EXISTS (SELECT 1 FROM sys_admin_station x " +
            "WHERE x.admin_id = g.admin_id AND x.tenant_id = g.tenant_id AND x.station_id = s.id))))";
    private static final RowMapper<AdminStation> STATION = (rs, row) -> new AdminStation(rs.getLong("id"),
            rs.getString("name"), rs.getString("city"), rs.getString("address"), rs.getLong("tenant_id"),
            rs.getString("station_code"), rs.getBoolean("published"));

    private final JdbcTemplate db;

    public AdminStationService(JdbcTemplate db) {
        this.db = db;
    }

    public StationPage<AdminStation> list(long adminId, long afterId, int size) {
        List<AdminStation> rows = db.query(SELECT + "WHERE s.id > ? AND " + CAN_READ + " ORDER BY s.id LIMIT ?",
                STATION, afterId, adminId, size + 1);
        return StationPage.from(rows, size);
    }

    public AdminStation detail(long adminId, long stationId) {
        List<AdminStation> rows = db.query(SELECT + "WHERE s.id = ? AND " + CAN_READ, STATION, stationId, adminId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    @Transactional
    public AdminStation setPublished(long adminId, long stationId, boolean published) {
        List<AdminStation> rows = db.query(SELECT + "WHERE s.id = ? AND " + CAN_PUBLISH + " FOR UPDATE",
                STATION, stationId, adminId);
        if (rows.isEmpty()) {
            return null;
        }
        AdminStation station = rows.get(0);
        if (station.published == published) {
            return station;
        }
        int updated = db.update("UPDATE charge_station s SET published = ? WHERE s.id = ? AND " + CAN_PUBLISH,
                published, stationId, adminId);
        if (updated == 0) {
            return null;
        }
        db.update("INSERT INTO sys_operation_log (admin_id, tenant_id, station_id, operation, old_published, " +
                "new_published) VALUES (?, ?, ?, 'STATION_PUBLICATION', ?, ?)",
                adminId, station.tenantId, stationId, station.published, published);
        return new AdminStation(stationId, station.getName(), station.getCity(), station.getAddress(),
                station.tenantId, station.stationCode, published);
    }
}
