package com.starcharge.server.owner;

import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

@Service
public class OwnerPoints {
    private final JdbcTemplate db;
    private static final String OWNED =
            " FROM member_purchase m JOIN member_point_entry e ON e.purchase_id=m.id"
                    + " LEFT JOIN refund_record r ON r.refund_no=e.refund_no"
                    + " LEFT JOIN payment_record p ON p.payment_no=COALESCE(e.payment_no,r.payment_no) AND p.tenant_id=m.tenant_id"
                    + " LEFT JOIN charge_order o ON o.order_no=p.order_no AND o.owner_id=m.owner_id AND o.tenant_id=m.tenant_id"
                    + " JOIN operator_tenant t ON t.id=m.tenant_id";
    private static final String VISIBLE =
            " WHERE m.owner_id=? AND (e.gift_purchase_id IS NOT NULL OR o.order_no IS NOT NULL)";

    OwnerPoints(JdbcTemplate db) {
        this.db = db;
    }

    public static class PointAccount {
        public final String tenantId, operatorName, balance;

        PointAccount(ResultSet row) throws SQLException {
            tenantId = row.getString("tenant_id");
            operatorName = row.getString("operator_name");
            balance = row.getBigDecimal("balance").toPlainString();
        }
    }

    public static class PointEntry {
        public final String id,
                tenantId,
                operatorName,
                sourceNo,
                amount,
                delta;
        @Schema(nullable = true, description = "仅充电实付或退款明细返回")
        public final String orderNo, stationName;

        @Schema(nullable = true, description = "仅会员赠分返回购买时的套餐名称")
        public final String planName;

        @Schema(nullable = true, description = "仅会员赠分返回购买时的套餐版本")
        public final Integer planRevision;

        @Schema(allowableValues = {"EARN", "REFUND", "MEMBERSHIP_GIFT"})
        public final String kind;

        public final long recordedAt;

        @Schema(nullable = true, description = "充电规则版本，0 表示系统默认；会员赠分不适用")
        public final Integer ruleVersion;

        @Schema(nullable = true, description = "充电原单每满一元的积分；会员赠分不适用")
        public final Integer pointsPerYuan;

        PointEntry(ResultSet row) throws SQLException {
            id = row.getString("id");
            tenantId = row.getString("tenant_id");
            operatorName = row.getString("operator_name");
            orderNo = row.getString("order_no");
            stationName = row.getString("station_name");
            boolean gift = row.getObject("gift_purchase_id") != null;
            kind =
                    gift
                            ? "MEMBERSHIP_GIFT"
                            : row.getString("refund_no") == null ? "EARN" : "REFUND";
            planName = gift ? row.getString("plan_name") : null;
            planRevision = gift ? row.getInt("plan_revision") : null;
            sourceNo = row.getString("source_no");
            amount = row.getBigDecimal("amount").toPlainString();
            delta = row.getBigDecimal("points_delta").toPlainString();
            ruleVersion = gift ? null : row.getInt("rule_version");
            pointsPerYuan = gift ? null : row.getInt("rate");
            recordedAt = row.getLong("recorded_ms");
        }
    }

    public static class PointPage {
        public final List<PointAccount> accounts;
        public final List<PointEntry> items;

        @Schema(nullable = true)
        public final String nextBeforeId;

        PointPage(List<PointAccount> accounts, List<PointEntry> rows, int size) {
            this.accounts = accounts;
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextBeforeId = more ? items.get(size - 1).id : null;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PointPage list(long owner, Long tenant, Long before, int size) {
        return list(owner, tenant, before, size, null);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PointPage listForTenant(long owner, long tenant, Long before, int size) {
        return list(owner, tenant, before, size, tenant);
    }

    private PointPage list(long owner, Long tenant, Long before, int size, Long accountTenant) {
        List<PointAccount> accounts =
                db.query(
                        "SELECT t.id AS tenant_id,t.name AS operator_name,SUM(e.points_delta) AS balance"
                                + OWNED
                                + VISIBLE
                                + (accountTenant == null ? "" : " AND m.tenant_id=?")
                                + " GROUP BY t.id,t.name ORDER BY t.id",
                        (row, index) -> new PointAccount(row),
                        accountTenant == null ? new Object[] {owner} : new Object[] {owner, accountTenant});
        List<Object> params = new ArrayList<>();
        params.add(owner);
        String scope = "";
        if (tenant != null) {
            scope += " AND m.tenant_id=?";
            params.add(tenant);
        }
        if (before != null) {
            scope += " AND e.id<?";
            params.add(before);
        }
        params.add(size + 1);
        List<PointEntry> entries =
                db.query(
                        "SELECT e.id,m.tenant_id,t.name AS operator_name,o.order_no,o.station_name,"
                                + " m.plan_name,m.plan_revision,e.gift_purchase_id,e.refund_no,COALESCE(e.payment_no,e.refund_no,m.purchase_no) AS source_no,COALESCE(r.amount,p.amount,m.price) AS amount,"
                                + " e.points_delta,e.recorded_ms,COALESCE(v.version_no,0) AS rule_version,COALESCE(v.points_per_yuan,1) AS rate"
                                + OWNED
                                + " LEFT JOIN member_point_rule v ON v.id=e.rule_id"
                                + VISIBLE
                                + scope
                                + " ORDER BY e.id DESC LIMIT ?",
                        (row, index) -> new PointEntry(row),
                        params.toArray());
        return new PointPage(accounts, entries, size);
    }
}
