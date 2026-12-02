package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class EquipmentRegistry {
    private static final String ONLINE = "d.connection_status='ONLINE' AND d.heartbeat_until>CURRENT_TIMESTAMP(3)";
    private static final String CONNECTION = "CASE WHEN " + ONLINE + " THEN 'ONLINE' ELSE 'OFFLINE' END AS connection_status";
    private static final String GUN_STATE = "CASE WHEN " + ONLINE + " THEN g.gun_status ELSE 'UNKNOWN' END AS gun_status";
    private static final String DEVICES = "SELECT d.id,station_id,device_code,name,manufacturer,model,last_heartbeat_at,maintenance_enabled," + CONNECTION + " FROM charge_device d ";
    private static final String GUNS = "SELECT (SELECT o.state FROM charge_order o WHERE o.active_gun_id=g.id) AS active_order_state,g.id,g.device_id,g.gun_no,g.connector_type,g.max_power_kw,g.qr_token," + GUN_STATE +
            " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id ";
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;

    private final StationPricing pricing;

    public EquipmentRegistry(JdbcTemplate db, AdminStationService stations, OperatorService operators, StationPricing pricing) {
        this.pricing = pricing;
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    public Page<Device> devices(long actor, long stationId, long after, int size) {
        stations.equipmentStation(actor, stationId, false);
        List<Device> rows = db.query(DEVICES + "WHERE station_id=? AND id>? ORDER BY id LIMIT ?",
                (rs, n) -> new Device(rs), stationId, after, size + 1);
        return new Page<>(rows, size, d -> d.id);
    }

    private Device deviceAt(long stationId, long deviceId) {
        List<Device> rows = db.query(DEVICES + "WHERE station_id=? AND id=?", (rs, n) -> new Device(rs), stationId, deviceId);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        return rows.get(0);
    }

    public Device detail(long actor, long stationId, long deviceId) {
        stations.equipmentStation(actor, stationId, false);
        return deviceAt(stationId, deviceId);
    }

    @Transactional
    public Device register(long actor, long stationId, DeviceRegistryController.NewDevice body) {
        AdminStation station = stations.equipmentStation(actor, stationId, true);
        String code = body.deviceCode.toUpperCase(Locale.ROOT);
        db.update("INSERT INTO charge_device (tenant_id,station_id,device_code,name,manufacturer,model) VALUES (?,?,?,?,?,?)",
                station.tenantId, stationId, code, body.name.trim(), body.manufacturer, body.model);
        operators.audit(actor, station.tenantId, stationId, "DEVICE_CREATE", null, code);
        return db.queryForObject(DEVICES + "WHERE station_id=? AND device_code=?", (rs, n) -> new Device(rs), stationId, code);
    }

    @Transactional
    public Device editDevice(long actor, long stationId, long deviceId, DeviceRegistryController.DeviceDetails body) {
        AdminStation station = stations.equipmentStation(actor, stationId, true);
        Device device = deviceAt(stationId, deviceId);
        db.update("UPDATE charge_device SET name=?,manufacturer=?,model=? WHERE station_id=? AND id=?",
                body.name.trim(), body.manufacturer, body.model, stationId, deviceId);
        operators.audit(actor, station.tenantId, stationId, "DEVICE_EDIT", null, device.deviceCode);
        return deviceAt(stationId, deviceId);
    }

    @Transactional
    public Device setMaintenance(long actor, long stationId, long deviceId, boolean enabled) {
        AdminStation station = stations.equipmentStation(actor, stationId, true);
        List<Device> rows = db.query(DEVICES + "WHERE station_id=? AND tenant_id=? AND id=? FOR UPDATE",
                (row, index) -> new Device(row), stationId, station.tenantId, deviceId);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        Device current = rows.get(0);
        if (current.maintenanceEnabled == enabled) return current;
        db.update("UPDATE charge_device SET maintenance_enabled=? WHERE id=?", enabled, deviceId);
        operators.audit(actor, station.tenantId, stationId,
                enabled ? "DEVICE_MAINTENANCE_ENABLE" : "DEVICE_MAINTENANCE_DISABLE", null, current.deviceCode);
        return deviceAt(stationId, deviceId);
    }

    public Page<Gun> guns(long actor, long stationId, long deviceId, long after, int size) {
        detail(actor, stationId, deviceId);
        List<Gun> rows = db.query(GUNS + "WHERE g.device_id=? AND g.id>? ORDER BY g.id LIMIT ?",
                (rs, n) -> new Gun(rs), deviceId, after, size + 1);
        return new Page<>(rows, size, g -> g.id);
    }

    @Transactional
    public Gun registerGun(long actor, long stationId, long deviceId, GunRegistryController.NewGun body) {
        AdminStation station = stations.equipmentStation(actor, stationId, true);
        Device device = deviceAt(stationId, deviceId);
        String gunNo = body.gunNo.toUpperCase(Locale.ROOT);
        String token = UUID.randomUUID().toString();
        db.update("INSERT INTO charge_gun (device_id,gun_no,connector_type,max_power_kw,qr_token) VALUES (?,?,?,?,?)",
                deviceId, gunNo, body.connectorType, body.maxPowerKw, token);
        operators.audit(actor, station.tenantId, stationId, "GUN_CREATE", null, device.deviceCode + "/" + gunNo);
        return db.queryForObject(GUNS + "WHERE qr_token=?", (rs, n) -> new Gun(rs), token);
    }

    @Transactional
    public Gun editGun(long actor, long stationId, long deviceId, long gunId, GunRegistryController.GunDetails body) {
        AdminStation station = stations.equipmentStation(actor, stationId, true);
        Device device = deviceAt(stationId, deviceId);
        List<Gun> rows = db.query(GUNS + "WHERE g.device_id=? AND g.id=?", (rs, n) -> new Gun(rs), deviceId, gunId);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        db.update("UPDATE charge_gun SET connector_type=?, max_power_kw=? WHERE device_id=? AND id=?",
                body.connectorType, body.maxPowerKw, deviceId, gunId);
        operators.audit(actor, station.tenantId, stationId, "GUN_EDIT", null, device.deviceCode + "/" + rows.get(0).gunNo);
        return db.queryForObject(GUNS + "WHERE g.device_id=? AND g.id=?", (rs, n) -> new Gun(rs), deviceId, gunId);
    }

    public ScannedGun scan(String token) {
        List<ScannedGun> rows = db.query("SELECT EXISTS(SELECT 1 FROM charge_order o WHERE o.active_gun_id=g.id) AS occupied, s.id AS station_id, s.name AS station_name, s.address, d.device_code, " + CONNECTION + ", " +
                "d.maintenance_enabled, g.gun_no, g.connector_type, g.max_power_kw, " + GUN_STATE + " FROM charge_gun g " +
                "JOIN charge_device d ON d.id=g.device_id JOIN charge_station s ON s.id=d.station_id " +
                "JOIN operator_tenant t ON t.id=s.tenant_id WHERE g.qr_token=? AND t.enabled=TRUE AND s.published=TRUE " +
                "AND s.operating_status='OPEN'", (rs, n) -> new ScannedGun(rs), token);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        ScannedGun gun = rows.get(0);
        gun.currentPrice = pricing.currentPrice(gun.stationId);
        return gun;
    }

    public static class Page<T> {
        public final List<T> items;
        public final String nextAfterId;
        Page(List<T> rows, int size, Function<T,String> id) {
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextAfterId = more ? id.apply(items.get(size - 1)) : null;
        }
    }

    public static class Device {
        public final String id, stationId, deviceCode, name, manufacturer, model, connectionStatus;
        @Schema(description = "维护模式；与设备连接状态分开")
        public final boolean maintenanceEnabled;
        public final java.time.Instant lastHeartbeatAt;
        Device(ResultSet rs) throws SQLException {
            java.sql.Timestamp seen = rs.getTimestamp("last_heartbeat_at");
            lastHeartbeatAt = seen == null ? null : seen.toInstant();
            id = rs.getString("id"); stationId = rs.getString("station_id"); deviceCode = rs.getString("device_code");
            name = rs.getString("name"); manufacturer = rs.getString("manufacturer"); model = rs.getString("model");
            connectionStatus = rs.getString("connection_status");
            maintenanceEnabled = rs.getBoolean("maintenance_enabled");
        }
    }

    public static class Gun {
        public final String id, deviceId, gunNo, connectorType, gunStatus, qrToken, activeOrderState;
        public final BigDecimal maxPowerKw;
        Gun(ResultSet rs) throws SQLException {
            activeOrderState=rs.getString("active_order_state");
            id = rs.getString("id"); deviceId = rs.getString("device_id"); gunNo = rs.getString("gun_no");
            connectorType = rs.getString("connector_type"); maxPowerKw = rs.getBigDecimal("max_power_kw");
            gunStatus = rs.getString("gun_status"); qrToken = rs.getString("qr_token");
        }
    }

    public static class ScannedGun {
        public final String stationName, address, deviceCode, connectionStatus, gunNo, connectorType, gunStatus;
        public final BigDecimal maxPowerKw;
        public final boolean occupied;
        @Schema(description = "维护期间不接受新的充电订单")
        public final boolean maintenanceEnabled;
        private final long stationId;
        public StationPricing.CurrentPrice currentPrice;
        ScannedGun(ResultSet rs) throws SQLException {
            occupied=rs.getBoolean("occupied");
            maintenanceEnabled = rs.getBoolean("maintenance_enabled");
            stationId = rs.getLong("station_id");
            stationName = rs.getString("station_name"); address = rs.getString("address"); deviceCode = rs.getString("device_code");
            connectionStatus = rs.getString("connection_status"); gunNo = rs.getString("gun_no");
            connectorType = rs.getString("connector_type"); maxPowerKw = rs.getBigDecimal("max_power_kw"); gunStatus = rs.getString("gun_status");
        }
    }
}
