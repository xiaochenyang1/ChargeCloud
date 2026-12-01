package com.starcharge.server.owner;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.starcharge.server.admin.AdminProblem;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OwnerWallet {
    public enum WalletKind {
        PAYMENT,
        MEMBERSHIP,
        DISCOUNT,
        REFUND
    }

    // Each branch is scoped to the owner. A charging bill can have several refund records.
    private static final String PAYMENT =
            "SELECT o.tenant_id,o.station_name,o.order_no,'PAYMENT' AS kind,p.id AS source_id,"
                    + " r.recorded_ms AS booked_at,r.amount,r.payment_no AS reference_no,r.trade_no,"
                    + " r.payment_no,r.channel_ms,NULL AS coupon_name,NULL AS coupon_no"
                    + " FROM charge_order o JOIN payment_record r ON r.order_no=o.order_no AND r.tenant_id=o.tenant_id"
                    + " JOIN payment_order p ON p.payment_no=r.payment_no WHERE o.owner_id=:owner";
    private static final String DISCOUNT =
            "SELECT o.tenant_id,o.station_name,o.order_no,'DISCOUNT' AS kind,o.id AS source_id,"
                    + " b.created_ms AS booked_at,b.discount_amount AS amount,b.bill_no AS reference_no,NULL AS trade_no,"
                    + " NULL AS payment_no,NULL AS channel_ms,c.name AS coupon_name,c.coupon_no"
                    + " FROM charge_order o JOIN charge_bill b ON b.order_no=o.order_no"
                    + " LEFT JOIN charge_owner_coupon c ON c.used_order=o.order_no AND c.owner_id=o.owner_id AND c.station_id=o.station_id"
                    + " WHERE o.owner_id=:owner AND b.discount_amount>0";
    private static final String REFUND =
            "SELECT o.tenant_id,o.station_name,o.order_no,'REFUND' AS kind,f.id AS source_id,"
                    + " r.recorded_ms AS booked_at,r.amount,r.refund_no AS reference_no,r.trade_no,"
                    + " r.payment_no,r.channel_ms,NULL AS coupon_name,NULL AS coupon_no"
                    + " FROM charge_order o JOIN refund_order f ON f.order_no=o.order_no AND f.tenant_id=o.tenant_id"
                    + " JOIN refund_record r ON r.refund_no=f.refund_no AND r.payment_no=f.payment_no AND r.tenant_id=f.tenant_id"
                    + " WHERE o.owner_id=:owner";
    private static final String MEMBERSHIP =
            "SELECT p.tenant_id,NULL AS station_name,p.purchase_no AS order_no,'MEMBERSHIP' AS kind,p.id AS source_id,"
                    + "p.recorded_ms AS booked_at,p.price AS amount,p.purchase_no AS reference_no,p.trade_no,p.purchase_no AS payment_no,"
                    + "p.channel_ms,NULL AS coupon_name,NULL AS coupon_no FROM member_purchase p WHERE p.owner_id=:owner AND p.state='PAID'";
    private static final String LEDGER =
            PAYMENT + " UNION ALL " + DISCOUNT + " UNION ALL " + REFUND + " UNION ALL " + MEMBERSHIP;
    private static final String FROM_LEDGER =
            " FROM (" + LEDGER + ") w JOIN operator_tenant t ON t.id=w.tenant_id";

    private final NamedParameterJdbcTemplate db;

    public OwnerWallet(NamedParameterJdbcTemplate db) {
        this.db = db;
    }

    public static class WalletTotals {
        @Schema(type = "string", example = "5.46", description = "人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal paid = BigDecimal.ZERO.setScale(2),
                discounted = BigDecimal.ZERO.setScale(2),
                refunded = BigDecimal.ZERO.setScale(2);

        @Schema(type = "string", example = "0.00", description = "实付减去已入账退款，人民币元")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal getNetPaid() {
            return paid.subtract(refunded);
        }
    }

    public static class WalletOperator {
        public final String id, name;

        WalletOperator(String id, String name) {
            this.id = id;
            this.name = name;
        }
    }

    public static class MemberSpending {
        public final WalletTotals summary = new WalletTotals();

        @Schema(type = "string", example = "5.46", description = "对应类别的累计实付，人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal chargingPaid = BigDecimal.ZERO.setScale(2),
                membershipPaid = BigDecimal.ZERO.setScale(2);
        public long chargingCount, membershipCount, refundCount;

        private void addGroup(ResultSet row) throws SQLException {
            BigDecimal amount = row.getBigDecimal("total");
            long count = row.getLong("entries");
            switch (WalletKind.valueOf(row.getString("kind"))) {
                case PAYMENT:
                    chargingPaid = chargingPaid.add(amount);
                    chargingCount += count;
                    break;
                case MEMBERSHIP:
                    membershipPaid = membershipPaid.add(amount);
                    membershipCount += count;
                    break;
                case REFUND:
                    summary.refunded = summary.refunded.add(amount);
                    refundCount += count;
                    break;
                case DISCOUNT:
                    summary.discounted = summary.discounted.add(amount);
                    break;
            }
            summary.paid = chargingPaid.add(membershipPaid);
        }
    }

    private static String totalsQuery(boolean oneTenant) {
        return "SELECT t.id,t.name,w.kind,SUM(w.amount) AS total,COUNT(*) AS entries"
                + FROM_LEDGER
                + (oneTenant ? " WHERE w.tenant_id=:tenant" : "")
                + " GROUP BY t.id,t.name,w.kind ORDER BY t.id,w.kind";
    }

    public MemberSpending spending(long owner, long tenant) {
        MemberSpending result = new MemberSpending();
        db.query(
                totalsQuery(true),
                new MapSqlParameterSource("owner", owner).addValue("tenant", tenant),
                result::addGroup);
        return result;
    }

    public static class WalletEntry {
        public final WalletKind kind;
        public final String tenantId, operatorName, orderNo, referenceNo;
        @Schema(nullable = true, description = "充电交易所属站点，会员实付按运营商归属")
        public final String stationName;
        @Schema(nullable = true)
        public final String tradeNo, paymentNo, couponName, couponNo;
        public final long bookedAt;

        @Schema(nullable = true)
        public final Long channelAt;

        @Schema(type = "string", example = "2.00", description = "实际入账或抵扣金额，人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public final BigDecimal amount;

        @JsonIgnore private final long sourceId;

        WalletEntry(ResultSet rs) throws SQLException {
            kind = WalletKind.valueOf(rs.getString("kind"));
            sourceId = rs.getLong("source_id");
            tenantId = rs.getString("tenant_id");
            operatorName = rs.getString("operator_name");
            stationName = rs.getString("station_name");
            orderNo = rs.getString("order_no");
            referenceNo = rs.getString("reference_no");
            tradeNo = rs.getString("trade_no");
            paymentNo = rs.getString("payment_no");
            couponName = rs.getString("coupon_name");
            couponNo = rs.getString("coupon_no");
            amount = rs.getBigDecimal("amount");
            bookedAt = rs.getLong("booked_at");
            long channel = rs.getLong("channel_ms");
            channelAt = rs.wasNull() ? null : channel;
        }
    }

    public static class WalletPage {
        public final WalletTotals summary;
        public final List<WalletOperator> operators = new ArrayList<>();
        public List<WalletEntry> items;

        @Schema(nullable = true, description = "下一页游标，末页为空")
        public String nextCursor;

        WalletPage(WalletTotals summary) {
            this.summary = summary;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public WalletPage list(long owner, Long tenant, WalletKind kind, String cursor, int size) {
        MapSqlParameterSource params = new MapSqlParameterSource("owner", owner);
        MemberSpending totals = new MemberSpending();
        WalletPage page = new WalletPage(totals.summary);
        String where = " WHERE 1=1";
        if (tenant != null) {
            where += " AND w.tenant_id=:tenant";
            params.addValue("tenant", tenant);
        }
        if (kind != null) {
            where += " AND w.kind=:kind";
            params.addValue("kind", kind.name());
        }
        if (cursor != null) {
            bindCursor(cursor, params);
            where += " AND (w.booked_at,w.kind,w.source_id)<(:time,:cursorKind,:id)";
        }
        db.query(
                totalsQuery(false),
                params,
                rs -> {
                    String id = rs.getString("id");
                    if (page.operators.isEmpty()
                            || !id.equals(page.operators.get(page.operators.size() - 1).id))
                        page.operators.add(new WalletOperator(id, rs.getString("name")));
                    if (tenant != null && tenant.longValue() != rs.getLong("id")) return;
                    totals.addGroup(rs);
                });
        params.addValue("limit", size + 1);
        page.items =
                db.query(
                        "SELECT w.*,t.name AS operator_name"
                                + FROM_LEDGER
                                + where
                                + " ORDER BY w.booked_at DESC,w.kind DESC,w.source_id DESC LIMIT :limit",
                        params,
                        (rs, i) -> new WalletEntry(rs));
        if (page.items.size() > size) {
            page.items.remove(size);
            WalletEntry last = page.items.get(size - 1);
            page.nextCursor = last.bookedAt + ":" + last.kind + ":" + last.sourceId;
        }
        return page;
    }

    private static void bindCursor(String cursor, MapSqlParameterSource params) {
        String[] parts = cursor.split(":", -1);
        try {
            if (parts.length != 3) throw new IllegalArgumentException();
            long time = Long.parseLong(parts[0]), id = Long.parseLong(parts[2]);
            if (id <= 0) throw new IllegalArgumentException();
            params.addValue("time", time)
                    .addValue("cursorKind", WalletKind.valueOf(parts[1]).name())
                    .addValue("id", id);
        } catch (IllegalArgumentException invalid) {
            throw new AdminProblem(
                    HttpStatus.BAD_REQUEST, "INVALID_WALLET_CURSOR", "钱包分页游标无效，请刷新明细");
        }
    }
}
