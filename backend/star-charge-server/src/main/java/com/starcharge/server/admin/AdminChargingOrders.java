package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class AdminChargingOrders {
    static final ZoneId BEIJING = ZoneId.of("Asia/Shanghai");
    static final int EXPORT_LIMIT = 2000;
    static final String ORDER_NUMBER = "[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}";
    private static final String PAYMENT = "CASE WHEN p.order_no IS NOT NULL THEN 'PAID'"
            + " WHEN b.order_no IS NULL THEN 'UNBILLED' WHEN b.payable=0 THEN 'FREE'"
            + " WHEN a.active_order IS NOT NULL THEN 'PENDING' ELSE 'UNPAID' END";
    private static final String SELECT = "SELECT o.id,o.order_no,o.station_id,o.station_name,o.owner_id,o.device_code,o.gun_no,"
            + "o.state,o.created_ms,o.started_ms,o.ended_ms,b.bill_no,b.energy_kwh,b.payable,p.amount AS paid_amount,"
            + PAYMENT + " AS payment_state FROM charge_order o"
            + " JOIN charge_station s ON s.id=o.station_id AND s.tenant_id=o.tenant_id"
            + " LEFT JOIN charge_bill b ON b.order_no=o.order_no"
            + " LEFT JOIN payment_record p ON p.order_no=o.order_no AND p.tenant_id=o.tenant_id"
            + " LEFT JOIN payment_order a ON a.active_order=o.order_no AND a.tenant_id=o.tenant_id AND a.state='PENDING'"
            + " WHERE " + AdminStationService.equipmentGrant("?");

    private final JdbcTemplate db;
    private final AdminStationService stations;

    AdminChargingOrders(JdbcTemplate db, AdminStationService stations) {
        this.db = db;
        this.stations = stations;
    }

    public enum OrderState {
        PENDING_START("待启动"), VERIFYING("待核实"), CHARGING("充电中"), STOPPING("停止中"), CANCELLED("已取消"),
        AWAITING_REVIEW("待核账"), PENDING_PAYMENT("待支付"), COMPLETED("已完成");

        final String label;
        OrderState(String label) { this.label = label; }

        static String labelFor(String state) {
            for (OrderState candidate : values()) if (candidate.name().equals(state)) return candidate.label;
            return state;
        }
    }

    public enum PaymentState {
        UNBILLED("未出账"), FREE("无需付款"), UNPAID("未付款"), PENDING("渠道待确认"), PAID("已入账");

        final String label;
        PaymentState(String label) { this.label = label; }
    }

    public static class AdminChargingOrder {
        public final String id, orderNo, stationId, stationName, ownerId, deviceCode, gunNo, state;
        public final PaymentState paymentState;
        public final long createdAt;
        @Schema(nullable = true)
        public final Long startedAt, endedAt;
        @Schema(nullable = true)
        public final String billNo, energyKwh, payable, paidAmount;

        AdminChargingOrder(ResultSet row) throws SQLException {
            id = row.getString("id");
            orderNo = row.getString("order_no");
            stationId = row.getString("station_id");
            stationName = row.getString("station_name");
            ownerId = row.getString("owner_id");
            deviceCode = row.getString("device_code");
            gunNo = row.getString("gun_no");
            state = row.getString("state");
            paymentState = PaymentState.valueOf(row.getString("payment_state"));
            createdAt = row.getLong("created_ms");
            startedAt = nullableLong(row, "started_ms");
            endedAt = nullableLong(row, "ended_ms");
            billNo = row.getString("bill_no");
            energyKwh = decimal(row, "energy_kwh");
            payable = decimal(row, "payable");
            paidAmount = decimal(row, "paid_amount");
        }
    }

    public static class AdminChargingOrderPage {
        public final List<AdminChargingOrder> items;
        @Schema(nullable = true, description = "下一页的 beforeId，末页为空")
        public final String nextBeforeId;

        AdminChargingOrderPage(List<AdminChargingOrder> rows, int size) {
            items = rows.size() > size ? rows.subList(0, size) : rows;
            nextBeforeId = rows.size() > size ? items.get(size - 1).id : null;
        }
    }

    static final class Filter {
        final LocalDate from, to;
        final Long stationId, ownerId;
        final String orderNo;
        final OrderState state;
        final PaymentState paymentState;

        Filter(LocalDate from, LocalDate to, Long stationId, Long ownerId, String orderNo,
                OrderState state, PaymentState paymentState) {
            long span = ChronoUnit.DAYS.between(from, to);
            if (span < 0 || span >= 31 || from.getYear() < 1 || to.getYear() > 9999)
                throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_ORDER_RANGE", "请选择有效的日期范围，最多 31 天（含起止日）");
            this.from = from;
            this.to = to;
            this.stationId = stationId;
            this.ownerId = ownerId;
            this.orderNo = orderNo;
            this.state = state;
            this.paymentState = paymentState;
        }
    }

    AdminChargingOrderPage list(long actor, Filter filter, Long beforeId, int size) {
        return new AdminChargingOrderPage(find(actor, filter, beforeId, size + 1), size);
    }

    AdminChargingOrderPage memberOrders(long actor, long tenant, long owner, Long beforeId, int size) {
        String scope = SELECT + " AND o.tenant_id=? AND o.owner_id=?";
        String sort = " ORDER BY o.id DESC LIMIT ?";
        List<AdminChargingOrder> rows = beforeId == null
                ? db.query(scope + sort, AdminChargingOrders::map, actor, tenant, owner, size + 1)
                : db.query(scope + " AND o.id<?" + sort, AdminChargingOrders::map, actor, tenant, owner, beforeId, size + 1);
        return new AdminChargingOrderPage(rows, size);
    }

    AdminChargingOrder detail(long actor, String orderNo) {
        List<AdminChargingOrder> rows = db.query(SELECT + " AND o.order_no=?", AdminChargingOrders::map, actor, orderNo);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        return rows.get(0);
    }

    byte[] export(long actor, Filter filter) {
        List<AdminChargingOrder> rows = find(actor, filter, null, EXPORT_LIMIT + 1);
        if (rows.size() > EXPORT_LIMIT)
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "ORDER_EXPORT_LIMIT", "导出最多 2000 条，请缩小筛选范围");
        return AdminChargingOrderWorkbook.write(rows);
    }

    private List<AdminChargingOrder> find(long actor, Filter filter, Long beforeId, int limit) {
        if (filter.stationId != null) stations.equipmentStation(actor, filter.stationId, false);
        StringBuilder sql = new StringBuilder(SELECT).append(" AND o.created_ms>=? AND o.created_ms<?");
        List<Object> params = new ArrayList<>();
        params.add(actor);
        params.add(midnight(filter.from));
        params.add(midnight(filter.to.plusDays(1)));
        condition(sql, params, "o.station_id=?", filter.stationId);
        condition(sql, params, "o.owner_id=?", filter.ownerId);
        condition(sql, params, "o.order_no=?", filter.orderNo);
        condition(sql, params, "o.state=?", filter.state == null ? null : filter.state.name());
        condition(sql, params, PAYMENT + "=?", filter.paymentState == null ? null : filter.paymentState.name());
        condition(sql, params, "o.id<?", beforeId);
        sql.append(" ORDER BY o.id DESC LIMIT ?");
        params.add(limit);
        return db.query(sql.toString(), AdminChargingOrders::map, params.toArray());
    }

    private static void condition(StringBuilder sql, List<Object> params, String clause, Object value) {
        if (value == null) return;
        sql.append(" AND ").append(clause);
        params.add(value);
    }

    private static long midnight(LocalDate date) { return date.atStartOfDay(BEIJING).toInstant().toEpochMilli(); }

    private static AdminChargingOrder map(ResultSet row, int index) throws SQLException { return new AdminChargingOrder(row); }

    private static Long nullableLong(ResultSet row, String column) throws SQLException {
        long value = row.getLong(column);
        return row.wasNull() ? null : value;
    }

    private static String decimal(ResultSet row, String column) throws SQLException {
        BigDecimal value = row.getBigDecimal(column);
        return value == null ? null : value.toPlainString();
    }
}
