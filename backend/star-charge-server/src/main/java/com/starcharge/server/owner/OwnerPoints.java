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
                    + " JOIN payment_record p ON p.payment_no=COALESCE(e.payment_no,r.payment_no) AND p.tenant_id=m.tenant_id"
                    + " JOIN charge_order o ON o.order_no=p.order_no AND o.owner_id=m.owner_id"
                    + " JOIN operator_tenant t ON t.id=m.tenant_id";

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
                orderNo,
                stationName,
                sourceNo,
                amount,
                delta;

        @Schema(allowableValues = {"EARN", "REFUND"})
        public final String kind;

        public final long recordedAt;

        @Schema(description = "原发分规则版本，0 表示系统默认")
        public final int ruleVersion;

        @Schema(description = "原单每满一元的积分")
        public final int pointsPerYuan;

        PointEntry(ResultSet row) throws SQLException {
            id = row.getString("id");
            tenantId = row.getString("tenant_id");
            operatorName = row.getString("operator_name");
            orderNo = row.getString("order_no");
            stationName = row.getString("station_name");
            kind = row.getString("refund_no") == null ? "EARN" : "REFUND";
            sourceNo = row.getString("source_no");
            amount = row.getBigDecimal("amount").toPlainString();
            delta = row.getBigDecimal("points_delta").toPlainString();
            ruleVersion = row.getInt("rule_version");
            pointsPerYuan = row.getInt("rate");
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
        List<PointAccount> accounts =
                db.query(
                        "SELECT t.id AS tenant_id,t.name AS operator_name,SUM(e.points_delta) AS balance"
                                + OWNED
                                + " WHERE m.owner_id=? GROUP BY t.id,t.name ORDER BY t.id",
                        (row, index) -> new PointAccount(row),
                        owner);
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
                                + " e.refund_no,COALESCE(e.payment_no,e.refund_no) AS source_no,COALESCE(r.amount,p.amount) AS amount,"
                                + " e.points_delta,e.recorded_ms,COALESCE(v.version_no,0) AS rule_version,COALESCE(v.points_per_yuan,1) AS rate"
                                + OWNED
                                + " LEFT JOIN member_point_rule v ON v.id=e.rule_id WHERE m.owner_id=?"
                                + scope
                                + " ORDER BY e.id DESC LIMIT ?",
                        (row, index) -> new PointEntry(row),
                        params.toArray());
        return new PointPage(accounts, entries, size);
    }
}
