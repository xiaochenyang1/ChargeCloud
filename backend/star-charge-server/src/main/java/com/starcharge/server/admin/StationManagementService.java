package com.starcharge.server.admin;

import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationManagementService {
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;

    public StationManagementService(JdbcTemplate db, AdminStationService stations, OperatorService operators) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    @Transactional
    public AdminStation create(long actor, long tenant, StationManagementController.NewStation body) {
        operators.requireOperator(actor, tenant);
        db.update("INSERT INTO charge_station (tenant_id,station_code,name,city,address,longitude,latitude," +
                        "opening_hours,contact_phone,operating_status) VALUES (?,?,?,?,?,?,?,?,?,?)",
                tenant, body.stationCode, body.name.trim(), body.city.trim(), body.address.trim(), body.longitude,
                body.latitude, body.openingHours, body.contactPhone, body.operatingStatus);
        long id = db.queryForObject("SELECT id FROM charge_station WHERE tenant_id=? AND station_code=?",
                Long.class, tenant, body.stationCode);
        operators.audit(actor, tenant, id, "STATION_CREATE", null, null);
        return stations.detail(actor, id);
    }

    @Transactional
    public AdminStation edit(long actor, long id, StationManagementController.StationDetails body) {
        AdminStation station = stations.writable(actor, id);
        db.update("UPDATE charge_station SET name=?,city=?,address=?,longitude=?,latitude=?,opening_hours=?," +
                        "contact_phone=?,operating_status=? WHERE id=? AND tenant_id=?", body.name.trim(), body.city.trim(),
                body.address.trim(), body.longitude, body.latitude, body.openingHours, body.contactPhone, body.operatingStatus,
                id, station.tenantId);
        operators.audit(actor, station.tenantId, id, "STATION_EDIT", null, null);
        return stations.detail(actor, id);
    }

    private List<String> assigned(long tenant, long id) {
        return db.queryForList("SELECT a.username FROM sys_admin_station x JOIN sys_admin a ON a.id=x.admin_id " +
                "WHERE x.tenant_id=? AND x.station_id=? ORDER BY a.username", String.class, tenant, id);
    }

    @Transactional
    public List<String> managers(long actor, long id) {
        return assigned(stations.writable(actor, id).tenantId, id);
    }

    @Transactional
    public List<String> createManager(long actor, long id, OperatorController.Credentials body) {
        AdminStation station = stations.writable(actor, id);
        long manager = operators.createMember(station.tenantId, body.username, body.password, "STATION_MANAGER");
        grant(actor, station, manager);
        return assigned(station.tenantId, id);
    }

    private void grant(long actor, AdminStation station, long manager) {
        db.update("INSERT INTO sys_admin_station (admin_id,tenant_id,station_id) VALUES (?,?,?)",
                manager, station.tenantId, station.getId());
        operators.audit(actor, station.tenantId, station.getId(), "STATION_MANAGER_GRANT", manager, null);
    }

    @Transactional
    public List<String> assign(long actor, long id, String username, boolean grant) {
        AdminStation station = stations.writable(actor, id);
        List<Long> matches = db.queryForList("SELECT a.id FROM sys_admin a JOIN sys_admin_role g ON g.admin_id=a.id " +
                "JOIN sys_role r ON r.id=g.role_id WHERE a.username=? AND g.tenant_id=? AND r.role_code='STATION_MANAGER' " +
                "AND (a.enabled=TRUE OR ?=FALSE) FOR UPDATE", Long.class, username, station.tenantId, grant);
        if (matches.isEmpty()) throw AdminProblem.notFound();
        long manager = matches.get(0);
        if (grant) {
            int existing = db.queryForObject("SELECT COUNT(*) FROM sys_admin_station WHERE admin_id=? AND tenant_id=? " +
                    "AND station_id=?", Integer.class, manager, station.tenantId, id);
            if (existing == 0) grant(actor, station, manager);
        } else {
            int removed = db.update("DELETE FROM sys_admin_station WHERE admin_id=? AND tenant_id=? AND station_id=?",
                    manager, station.tenantId, id);
            if (removed > 0) operators.audit(actor, station.tenantId, id, "STATION_MANAGER_REVOKE", manager, null);
        }
        return assigned(station.tenantId, id);
    }
}
