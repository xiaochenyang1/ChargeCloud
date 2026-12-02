package com.starcharge.server.owner;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.StationPricing;
import com.starcharge.server.admin.StopCommands;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

@Service
public class ChargingOrders {
    private static final String VIEW =
            "SELECT o.*,c.acknowledged,s.requested_ms,s.acknowledged AS stop_acknowledged FROM"
                + " charge_order o JOIN charge_start_command c ON c.order_no=o.order_no LEFT JOIN"
                + " charge_stop_command s ON s.order_no=o.order_no WHERE o.owner_id=? ";
    private final JdbcTemplate db;
    private final StationPricing pricing;
    private final Clock clock;
    private final StopCommands stops;
    private final int timeout;

    ChargingOrders(
            JdbcTemplate db,
            StationPricing pricing,
            Clock clock,
            StopCommands stops,
            @Value("${DEVICE_START_TIMEOUT_SECONDS:60}") int timeout) {
        this.db = db;
        this.pricing = pricing;
        this.clock = clock;
        this.stops = stops;
        this.timeout = timeout;
        if (timeout < 1 || timeout > 3600)
            throw new IllegalArgumentException("启动指令有效期须在 1 至 3600 秒之间");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderView start(long owner, OwnerOrderController.StartCharging body) {
        if (db.queryForList(
                        "SELECT id FROM charge_owner WHERE id=? AND enabled=TRUE FOR UPDATE",
                        Long.class,
                        owner)
                .isEmpty()) throw missing();
        List<OrderView> prior =
                db.query(
                        VIEW + "AND o.client_request_id=?",
                        (rs, n) -> new OrderView(rs),
                        owner,
                        body.requestId);
        if (!prior.isEmpty()) {
            OrderView existing = prior.get(0);
            if (!existing.gunToken.equalsIgnoreCase(body.gunToken) || !existing.matches(body))
                throw conflict("REQUEST_REUSED", "本次请求编号已用于其他启动参数");
            return existing;
        }
        List<Long> sites =
                db.queryForList(
                        "SELECT d.station_id FROM charge_device d JOIN charge_gun g ON"
                                + " g.device_id=d.id WHERE g.qr_token=?",
                        Long.class,
                        body.gunToken);
        if (sites.isEmpty()) throw missing();
        long site = sites.get(0);
        List<String> names =
                db.queryForList(
                        "SELECT name FROM charge_station WHERE id=? AND published=TRUE AND"
                                + " operating_status='OPEN' FOR UPDATE",
                        String.class,
                        site);
        if (names.isEmpty()) throw missing();
        // 与维护开关按相同顺序锁定站点和设备。
        List<StartDevice> devices =
                db.query(
                        "SELECT d.id,d.maintenance_enabled FROM charge_device d JOIN operator_tenant t ON"
                                + " t.id=d.tenant_id WHERE d.station_id=? AND t.enabled=TRUE AND"
                                + " d.id=(SELECT device_id FROM charge_gun WHERE qr_token=?) FOR"
                                + " UPDATE",
                        (row, index) -> new StartDevice(row.getLong("id"), row.getBoolean("maintenance_enabled")),
                        site,
                        body.gunToken);
        if (devices.isEmpty()) throw missing();
        StartDevice device = devices.get(0);
        if (device.maintenanceEnabled) throw conflict("DEVICE_MAINTENANCE", "设备维护中，暂不接受新订单");
        List<Long> guns =
                db.queryForList(
                        "SELECT id FROM charge_gun WHERE device_id=? AND qr_token=? AND"
                                + " gun_status='IDLE' FOR UPDATE",
                        Long.class,
                        device.id,
                        body.gunToken);
        if (guns.isEmpty()) throw conflict("GUN_UNAVAILABLE", "充电枪当前不可启动");
        long gun = guns.get(0);
        if (!db.queryForList("SELECT id FROM charge_order WHERE active_gun_id=?", Long.class, gun)
                .isEmpty()) throw conflict("GUN_OCCUPIED", "该枪已有充电订单");
        StationPricing.CurrentPrice price = pricing.currentPrice(site);
        if (price == null
                || price.versionNo != body.versionNo
                || !price.band.equals(body.band)
                || price.electricityRate.compareTo(body.electricityRate) != 0
                || price.serviceRate.compareTo(body.serviceRate) != 0)
            throw conflict("PRICE_CHANGED", "费率已变更，请刷新并重新确认");
        String number = UUID.randomUUID().toString();
        long now = clock.millis();
        int created =
                db.update(
                        "INSERT INTO charge_order"
                            + " (order_no,owner_id,client_request_id,tenant_id,station_id,device_id,gun_id,active_gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)"
                            + " SELECT"
                            + " ?,?,?,d.tenant_id,d.station_id,d.id,g.id,g.id,?,d.device_code,g.gun_no,g.qr_token,?,?,?,?,'PENDING_START',?"
                            + " FROM charge_device d JOIN charge_gun g ON g.device_id=d.id WHERE"
                            + " g.id=? AND d.connection_status='ONLINE' AND"
                            + " d.heartbeat_until>CURRENT_TIMESTAMP(3)",
                        number,
                        owner,
                        body.requestId,
                        names.get(0),
                        price.versionNo,
                        price.band,
                        price.electricityRate,
                        price.serviceRate,
                        now,
                        gun);
        if (created != 1) throw conflict("DEVICE_OFFLINE", "设备已离线，请重新查询");
        int periods =
                db.update(
                        "INSERT INTO"
                            + " charge_order_price_period(order_no,day_key,start_time,band,electricity_rate,service_rate)"
                            + " SELECT"
                            + " ?,p.day_key,p.start_time,p.band,p.electricity_rate,p.service_rate"
                            + " FROM charge_price_period p JOIN charge_price_rule r ON"
                            + " r.id=p.rule_id WHERE r.station_id=? AND r.version_no=?",
                        number,
                        site,
                        price.versionNo);
        if (periods == 0) throw new IllegalStateException("生效费率缺少时段");
        db.update(
                "INSERT INTO charge_start_command(command_id,order_no,session_id,expires_ms)"
                        + " VALUES(?,?,?,?)",
                UUID.randomUUID().toString(),
                number,
                UUID.randomUUID().toString(),
                now + timeout * 1000L);
        return detail(owner, number);
    }

    private static class StartDevice {
        final long id;
        final boolean maintenanceEnabled;

        StartDevice(long id, boolean maintenanceEnabled) {
            this.id = id;
            this.maintenanceEnabled = maintenanceEnabled;
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public OrderView stop(long owner, String number) {
        stops.request(owner, number);
        return detail(owner, number);
    }

    public OrderView detail(long owner, String number) {
        List<OrderView> rows =
                db.query(VIEW + "AND o.order_no=?", (rs, n) -> new OrderView(rs), owner, number);
        if (rows.isEmpty()) throw missing();
        return rows.get(0);
    }

    public OrderPage list(long owner, Long before, int size) {
        String sort = "ORDER BY o.id DESC LIMIT ?";
        List<OrderView> rows =
                before == null
                        ? db.query(VIEW + sort, (rs, n) -> new OrderView(rs), owner, size + 1)
                        : db.query(
                                VIEW + "AND o.id<? " + sort,
                                (rs, n) -> new OrderView(rs),
                                owner,
                                before,
                                size + 1);
        return new OrderPage(rows, size);
    }

    private static AdminProblem missing() {
        return new AdminProblem(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "记录不存在或无权访问");
    }

    private static AdminProblem conflict(String code, String message) {
        return new AdminProblem(HttpStatus.CONFLICT, code, message);
    }

    public static class OrderPage {
        public final List<OrderView> items;
        public final String nextBeforeId;

        OrderPage(List<OrderView> rows, int size) {
            items = rows.size() > size ? rows.subList(0, size) : rows;
            nextBeforeId = rows.size() > size ? items.get(size - 1).id : null;
        }
    }

    public static class OrderView {
        public final String id, orderNo, stationName, deviceCode, gunNo, state, reason, band;
        private final String gunToken;
        public final int versionNo;
        public final long createdAt;
        public final Long startedAt, endedAt, stopRequestedAt;
        public final BigDecimal startMeterKwh, endMeterKwh, electricityRate, serviceRate;
        public final boolean acknowledged, stopAcknowledged;

        OrderView(ResultSet rs) throws SQLException {
            id = rs.getString("id");
            orderNo = rs.getString("order_no");
            stationName = rs.getString("station_name");
            deviceCode = rs.getString("device_code");
            gunNo = rs.getString("gun_no");
            gunToken = rs.getString("qr_token");
            state = rs.getString("state");
            reason = rs.getString("reason");
            versionNo = rs.getInt("price_version");
            band = rs.getString("band");
            createdAt = rs.getLong("created_ms");
            startedAt = rs.getObject("started_ms", Long.class);
            endedAt = rs.getObject("ended_ms", Long.class);
            stopRequestedAt = rs.getObject("requested_ms", Long.class);
            stopAcknowledged = rs.getBoolean("stop_acknowledged");
            endMeterKwh = rs.getBigDecimal("end_meter_kwh");
            startMeterKwh = rs.getBigDecimal("start_meter_kwh");
            electricityRate = rs.getBigDecimal("electricity_rate");
            serviceRate = rs.getBigDecimal("service_rate");
            acknowledged = rs.getBoolean("acknowledged");
        }

        boolean matches(OwnerOrderController.StartCharging b) {
            return versionNo == b.versionNo
                    && band.equals(b.band)
                    && electricityRate.compareTo(b.electricityRate) == 0
                    && serviceRate.compareTo(b.serviceRate) == 0;
        }
    }
}
