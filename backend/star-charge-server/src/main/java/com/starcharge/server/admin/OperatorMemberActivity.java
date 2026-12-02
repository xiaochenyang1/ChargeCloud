package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class OperatorMemberActivity {
    private static final String ORDERS = " FROM charge_order o WHERE o.tenant_id=:tenant AND o.owner_id=:owner";
    private static final String EVENTS =
            "SELECT o.created_ms AS event_ms,'ORDER_CREATED' AS kind,o.id AS source_id,"
                    + " o.order_no AS reference_no,o.station_name AS subject,NULL AS amount" + ORDERS
                    + " UNION ALL SELECT o.started_ms,'CHARGING_STARTED',o.id,o.order_no,o.station_name,NULL"
                    + ORDERS + " AND o.started_ms IS NOT NULL"
                    + " UNION ALL SELECT o.ended_ms,'CHARGING_ENDED',o.id,o.order_no,o.station_name,NULL"
                    + ORDERS + " AND o.started_ms IS NOT NULL AND o.ended_ms IS NOT NULL"
                    + " UNION ALL SELECT r.recorded_ms,'PAYMENT',p.id,o.order_no,o.station_name,r.amount"
                    + " FROM charge_order o JOIN payment_record r ON r.order_no=o.order_no AND r.tenant_id=o.tenant_id"
                    + " JOIN payment_order p ON p.payment_no=r.payment_no WHERE o.tenant_id=:tenant AND o.owner_id=:owner"
                    + " UNION ALL SELECT r.recorded_ms,'REFUND',f.id,o.order_no,o.station_name,r.amount"
                    + " FROM charge_order o JOIN refund_order f ON f.order_no=o.order_no AND f.tenant_id=o.tenant_id"
                    + " JOIN refund_record r ON r.refund_no=f.refund_no AND r.payment_no=f.payment_no AND r.tenant_id=f.tenant_id"
                    + " WHERE o.tenant_id=:tenant AND o.owner_id=:owner"
                    + " UNION ALL SELECT p.recorded_ms,'MEMBERSHIP_PAID',p.id,p.purchase_no,p.plan_name,p.price"
                    + " FROM member_purchase p WHERE p.tenant_id=:tenant AND p.owner_id=:owner AND p.state='PAID'"
                    + " UNION ALL SELECT c.issued_ms,'COUPON_ISSUED',c.id,c.coupon_no,c.name,NULL"
                    + " FROM charge_owner_coupon c JOIN charge_station s ON s.id=c.station_id"
                    + " WHERE s.tenant_id=:tenant AND c.owner_id=:owner";

    private final NamedParameterJdbcTemplate db;

    OperatorMemberActivity(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    public enum EventKind {
        ORDER_CREATED, CHARGING_STARTED, CHARGING_ENDED, PAYMENT, REFUND, MEMBERSHIP_PAID, COUPON_ISSUED
    }

    public static class MemberActivityEntry {
        @Schema(description = "时间线内的稳定记录标识")
        public final String id;
        public final EventKind kind;
        @Schema(description = "记录的业务时间，Unix 毫秒")
        public final long occurredAt;
        @Schema(description = "充电订单号、会员购买单号或券号，不含渠道交易号")
        public final String referenceNo;
        @Schema(description = "下单时的站点名、套餐名或券名")
        public final String subject;
        @Schema(nullable = true, description = "已入账金额，元，两位小数字符串；退款为正数，非资金事件为空")
        public final String amount;

        MemberActivityEntry(ResultSet row) throws SQLException {
            kind = EventKind.valueOf(row.getString("kind"));
            id = kind.name() + ":" + row.getLong("source_id");
            occurredAt = row.getLong("event_ms");
            referenceNo = row.getString("reference_no");
            subject = row.getString("subject");
            BigDecimal money = row.getBigDecimal("amount");
            amount = money == null ? null : money.setScale(2).toPlainString();
        }
    }

    public static class MemberActivityPage {
        public final List<MemberActivityEntry> items;
        @Schema(nullable = true, description = "原样传给下一页的 cursor；末页为空")
        public final String nextCursor;

        MemberActivityPage(List<MemberActivityEntry> rows, int size) {
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            MemberActivityEntry last = more ? items.get(size - 1) : null;
            nextCursor = last == null ? null : last.occurredAt + ":" + last.id;
        }
    }

    MemberActivityPage list(long tenant, long owner, String cursor, int size) {
        MapSqlParameterSource args = new MapSqlParameterSource("tenant", tenant)
                .addValue("owner", owner).addValue("fetch", size + 1);
        String scope = "";
        if (cursor != null) {
            bindCursor(cursor, args);
            scope = " WHERE (event_ms,kind,source_id)<(:eventTime,:eventKind,:sourceId)";
        }
        List<MemberActivityEntry> rows = db.query("SELECT * FROM (" + EVENTS + ") activity" + scope
                        + " ORDER BY event_ms DESC,kind DESC,source_id DESC LIMIT :fetch",
                args, (row, index) -> new MemberActivityEntry(row));
        return new MemberActivityPage(rows, size);
    }

    private static void bindCursor(String cursor, MapSqlParameterSource args) {
        String[] parts = cursor.split(":", -1);
        try {
            if (parts.length == 3 && parts[0].matches("[0-9]{1,19}") && parts[2].matches("[1-9][0-9]{0,18}")) {
                args.addValue("eventTime", Long.parseLong(parts[0]))
                        .addValue("eventKind", EventKind.valueOf(parts[1]).name())
                        .addValue("sourceId", Long.parseLong(parts[2]));
                return;
            }
        } catch (IllegalArgumentException invalid) {
            throw invalidCursor();
        }
        throw invalidCursor();
    }

    private static AdminProblem invalidCursor() {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_ACTIVITY_CURSOR", "业务动态游标无效，请从第一页重新查询");
    }
}
