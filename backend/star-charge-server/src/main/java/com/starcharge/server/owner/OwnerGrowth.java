package com.starcharge.server.owner;

import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

@Service
public class OwnerGrowth {
    private static final String OWNED =
            " FROM charge_order o JOIN member_growth_entry e ON e.order_no=o.order_no AND e.tenant_id=o.tenant_id JOIN operator_tenant t ON t.id=e.tenant_id";
    private final JdbcTemplate db;

    OwnerGrowth(JdbcTemplate db) {
        this.db = db;
    }

    public static class GrowthAccount {
        public final String tenantId, operatorName, balance;

        GrowthAccount(ResultSet row) throws SQLException {
            tenantId = row.getString("tenant_id");
            operatorName = row.getString("operator_name");
            balance = row.getBigDecimal("balance").toPlainString();
        }
    }

    public static class GrowthEntry {
        public final String id,
                tenantId,
                operatorName,
                stationName,
                orderNo,
                sourceNo,
                amount,
                delta;

        @Schema(allowableValues = {"EARN", "REFUND"})
        public final String kind;

        public final int ruleVersion, growthPerYuan;
        public final long recordedAt;

        GrowthEntry(ResultSet row) throws SQLException {
            id = row.getString("id");
            tenantId = row.getString("tenant_id");
            operatorName = row.getString("operator_name");
            stationName = row.getString("station_name");
            orderNo = row.getString("order_no");
            sourceNo = row.getString("source_no");
            amount = row.getBigDecimal("amount").toPlainString();
            delta = row.getBigDecimal("growth_delta").toPlainString();
            kind = row.getString("refund_no") == null ? "EARN" : "REFUND";
            ruleVersion = row.getInt("rule_version");
            growthPerYuan = row.getInt("growth_per_yuan");
            recordedAt = row.getLong("recorded_ms");
        }
    }

    public static class GrowthPage {
        public final List<GrowthAccount> accounts;
        public final List<GrowthEntry> items;

        @Schema(nullable = true)
        public final String nextBeforeId;

        GrowthPage(List<GrowthAccount> accounts, List<GrowthEntry> rows, int size) {
            this.accounts = accounts;
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextBeforeId = more ? items.get(size - 1).id : null;
        }
    }

    List<GrowthAccount> balances(long owner, List<Long> tenants) {
        List<Long> args = new ArrayList<>();
        args.add(owner);
        String scope = " WHERE o.owner_id=?";
        if (tenants != null) {
            if (tenants.isEmpty()) return Collections.emptyList();
            scope +=
                    " AND e.tenant_id IN ("
                            + String.join(",", Collections.nCopies(tenants.size(), "?"))
                            + ")";
            args.addAll(tenants);
        }
        return db.query(
                "SELECT e.tenant_id,t.name AS operator_name,SUM(e.growth_delta) AS balance"
                        + OWNED
                        + scope
                        + " GROUP BY e.tenant_id,t.name ORDER BY e.tenant_id",
                (row, index) -> new GrowthAccount(row),
                args.toArray());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GrowthPage list(long owner, Long tenant, Long before, int size) {
        List<GrowthAccount> accounts = balances(owner, null);
        List<Object> args = new ArrayList<>();
        args.add(owner);
        String scope = " WHERE o.owner_id=?";
        if (tenant != null) {
            scope += " AND e.tenant_id=?";
            args.add(tenant);
        }
        if (before != null) {
            scope += " AND e.id<?";
            args.add(before);
        }
        args.add(size + 1);
        List<GrowthEntry> rows =
                db.query(
                        "SELECT e.id,e.tenant_id,t.name AS operator_name,o.station_name,e.order_no,e.refund_no,COALESCE(e.refund_no,e.payment_no) AS source_no,"
                                + " COALESCE(r.amount,p.amount) AS amount,e.growth_delta,e.recorded_ms,e.rule_version,v.growth_per_yuan"
                                + OWNED
                                + " JOIN member_growth_rule v ON v.tenant_id=e.tenant_id AND v.version_no=e.rule_version JOIN payment_record p ON p.payment_no=e.payment_no LEFT JOIN refund_record r ON r.refund_no=e.refund_no"
                                + scope
                                + " ORDER BY e.id DESC LIMIT ?",
                        (row, index) -> new GrowthEntry(row),
                        args.toArray());
        return new GrowthPage(accounts, rows, size);
    }
}
