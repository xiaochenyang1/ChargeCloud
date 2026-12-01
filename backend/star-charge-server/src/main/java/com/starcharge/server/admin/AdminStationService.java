package com.starcharge.server.admin;

import com.starcharge.server.station.StationPage;
import java.util.List;
import java.util.ArrayList;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AdminStationService {
    private static final String SELECT = "SELECT s.id, s.name, s.city, s.address, s.tenant_id, " +
            "s.station_code, s.published, s.longitude, s.latitude, s.opening_hours, s.contact_phone, s.operating_status FROM charge_station s ";
    private static final String GRANTS = "EXISTS (SELECT 1 FROM sys_admin_role g " +
            "JOIN sys_role r ON r.id = g.role_id " +
            "JOIN operator_tenant t ON t.id = g.tenant_id " +
            "JOIN sys_admin a ON a.id = g.admin_id " +
            "WHERE g.tenant_id = s.tenant_id AND t.enabled = TRUE AND a.enabled = TRUE AND g.admin_id = ";
    private static final String CAN_PUBLISH = GRANTS + "? AND r.role_code = 'OPERATOR_ADMIN')";
    private static final String CAN_READ = equipmentGrant("?");

    static String equipmentGrant(String adminIdExpression) {
        return GRANTS + adminIdExpression + " AND (r.role_code = 'OPERATOR_ADMIN' OR " +
            "(r.role_code = 'STATION_MANAGER' AND EXISTS (SELECT 1 FROM sys_admin_station x " +
            "WHERE x.admin_id = g.admin_id AND x.tenant_id = g.tenant_id AND x.station_id = s.id))))";
    }
    private static final RowMapper<AdminStation> STATION = (rs, row) -> new AdminStation(rs.getLong("id"),
            rs.getString("name"), rs.getString("city"), rs.getString("address"), rs.getLong("tenant_id"),
            rs.getString("station_code"), rs.getBoolean("published"), rs.getBigDecimal("longitude"),
            rs.getBigDecimal("latitude"), rs.getString("opening_hours"), rs.getString("contact_phone"),
            rs.getString("operating_status"));

    private final JdbcTemplate db;

    public AdminStationService(JdbcTemplate db) {
        this.db = db;
    }

    public StationPage<AdminStation> list(
            long adminId, long afterId, int size, Long tenantId, boolean publicOnly) {
        List<Object> params = new ArrayList<>();
        params.add(afterId);
        params.add(adminId);
        if (tenantId != null) params.add(tenantId);
        params.add(size + 1);
        List<AdminStation> rows =
                db.query(
                        SELECT
                                + "WHERE s.id > ? AND "
                                + CAN_READ
                                + (tenantId == null ? "" : " AND s.tenant_id=?")
                                + (publicOnly
                                        ? " AND s.published=TRUE AND s.operating_status='OPEN'"
                                        : "")
                                + " ORDER BY s.id LIMIT ?",
                        STATION,
                        params.toArray());
        return StationPage.from(rows, size);
    }

    public AdminStation detail(long adminId, long stationId) {
        return findReadable(adminId, stationId, false);
    }

    private AdminStation findReadable(long adminId, long stationId, boolean lock) {
        String query = SELECT + "WHERE s.id = ? AND " + CAN_READ + (lock ? " FOR UPDATE" : "");
        List<AdminStation> rows = db.query(query, STATION, stationId, adminId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    AdminStation equipmentStation(long actor, long stationId, boolean lock) {
        AdminStation station = findReadable(actor, stationId, lock);
        if (station == null) throw AdminProblem.notFound();
        return station;
    }

    boolean canManage(long actor, long station) {
        return db.queryForObject("SELECT COUNT(*) FROM charge_station s WHERE s.id=? AND " + CAN_PUBLISH,
                Integer.class, station, actor) > 0;
    }

    public AdminStation writable(long adminId, long stationId) {
        List<AdminStation> rows = db.query(SELECT + "WHERE s.id = ? AND " + CAN_PUBLISH + " FOR UPDATE",
                STATION, stationId, adminId);
        if (rows.isEmpty()) {
            throw new AdminProblem(HttpStatus.NOT_FOUND,
                    "STATION_NOT_FOUND", "站点不存在或无操作权限");
        }
        return rows.get(0);
    }

    @Transactional
    public AdminStation setPublished(long adminId, long stationId, boolean published) {
        AdminStation station = writable(adminId, stationId);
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
        return detail(adminId, stationId);
    }
}
