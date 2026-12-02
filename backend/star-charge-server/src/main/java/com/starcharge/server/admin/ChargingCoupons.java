package com.starcharge.server.admin;

import com.starcharge.server.admin.CouponController.CouponType;
import io.swagger.v3.oas.annotations.media.Schema;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.*;
import java.time.Clock;
import java.util.*;

@Service
public class ChargingCoupons {
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final Clock clock;

    ChargingCoupons(JdbcTemplate db, AdminStationService stations, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.clock = clock;
    }

    private static final String VIEW =
            "SELECT c.*,s.name AS station_name FROM charge_owner_coupon c JOIN charge_station s ON"
                + " s.id=c.station_id ";

    public static class Coupon {
        public final String id, couponNo, stationName, name, state, usedOrder;

        @Schema(allowableValues = {"MANUAL", "CAMPAIGN", "MEMBERSHIP"})
        public final String sourceKind;

        @Schema(nullable = true, description = "会员赠券的来源购买单号；其他来源为空")
        public final String membershipPurchaseNo;

        public final long issuedAt, expiresAt;
        public final Long usedAt;
        public final CouponType couponType;

        @Schema(nullable = true)
        public final Integer payPercent;

        @Schema(nullable = true)
        public final BigDecimal amount;

        public final BigDecimal minimumAmount;
        private final String sourceOrder;

        Coupon(ResultSet rs, long now) throws SQLException {
            id = rs.getString("id");
            couponNo = rs.getString("coupon_no");
            stationName = rs.getString("station_name");
            name = rs.getString("name");
            amount = rs.getBigDecimal("amount");
            payPercent = rs.getObject("pay_percent", Integer.class);
            couponType = CouponType.forPercent(payPercent);
            minimumAmount = rs.getBigDecimal("minimum_amount");
            issuedAt = rs.getLong("issued_ms");
            expiresAt = rs.getLong("expires_ms");
            usedOrder = rs.getString("used_order");
            usedAt = rs.getObject("used_ms", Long.class);
            sourceOrder = rs.getString("source_order");
            membershipPurchaseNo = rs.getString("membership_purchase_no");
            sourceKind =
                    membershipPurchaseNo != null
                            ? "MEMBERSHIP"
                            : sourceOrder != null ? "MANUAL" : "CAMPAIGN";
            state = usedOrder != null ? "USED" : (expiresAt <= now ? "EXPIRED" : "AVAILABLE");
        }
    }

    public static class Page {
        public List<Coupon> items;
        public String nextBeforeId;
    }

    Coupon claimed(long owner, long campaign, long now) {
        List<Coupon> rows =
                db.query(
                        VIEW + "WHERE c.owner_id=? AND c.campaign_id=?",
                        (row, index) -> new Coupon(row, now),
                        owner,
                        campaign);
        return rows.isEmpty() ? null : rows.get(0);
    }

    public Page list(long owner, Long before, int size, String purchaseNo) {
        return list(owner, null, before, size, purchaseNo);
    }

    Page listForTenant(long owner, long tenant, Long before, int size) {
        return list(owner, tenant, before, size, null);
    }

    private Page list(long owner, Long tenant, Long before, int size, String purchaseNo) {
        long now = clock.millis();
        List<Object> params = new ArrayList<>();
        params.add(owner);
        params.add(before == null ? Long.MAX_VALUE : before);
        if (tenant != null) params.add(tenant);
        if (purchaseNo != null) params.add(purchaseNo);
        params.add(size + 1);
        List<Coupon> rows =
                db.query(
                        VIEW
                                + "WHERE c.owner_id=? AND c.id<?"
                                + (tenant == null ? "" : " AND s.tenant_id=?")
                                + (purchaseNo == null ? "" : " AND c.membership_purchase_no=?")
                                + " ORDER BY c.id DESC LIMIT ?",
                        (rs, i) -> new Coupon(rs, now),
                        params.toArray());
        Page page = new Page();
        page.items = rows.size() > size ? rows.subList(0, size) : rows;
        page.nextBeforeId = rows.size() > size ? rows.get(size - 1).id : null;
        return page;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Coupon issue(long actor, long station, String order, CouponController.Issue body) {
        stations.writable(actor, station);
        List<Long> owners =
                db.queryForList(
                        "SELECT owner_id FROM charge_order WHERE station_id=? AND order_no=? AND"
                            + " ended_ms IS NOT NULL",
                        Long.class,
                        station,
                        order);
        if (owners.isEmpty()) throw AdminProblem.notFound();
        long now = clock.millis();
        long duration = body.validDays * 86400000L;
        List<Coupon> prior =
                db.query(
                        VIEW + "WHERE c.station_id=? AND c.issued_by=? AND c.request_id=?",
                        (rs, i) -> new Coupon(rs, now),
                        station,
                        actor,
                        body.requestId.toString());
        if (!prior.isEmpty()) {
            Coupon c = prior.get(0);
            if (!order.equals(c.sourceOrder)
                    || !body.name.trim().equals(c.name)
                    || !body.matchesBenefit(c.amount, c.payPercent)
                    || c.minimumAmount.compareTo(body.minimumAmount) != 0
                    || c.expiresAt - c.issuedAt != duration)
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "COUPON_REQUEST_REUSED", "请求编号已用于另一笔发券操作");
            return c;
        }
        String number = UUID.randomUUID().toString();
        db.update(
                "INSERT INTO"
                        + " charge_owner_coupon(coupon_no,station_id,owner_id,source_order,issued_by,request_id,name,amount,pay_percent,minimum_amount,issued_ms,expires_ms)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                number,
                station,
                owners.get(0),
                order,
                actor,
                body.requestId.toString(),
                body.name.trim(),
                body.amount,
                body.payPercent,
                body.minimumAmount,
                now,
                now + duration);
        return db.queryForObject(
                VIEW + "WHERE c.coupon_no=?", (rs, i) -> new Coupon(rs, now), number);
    }

    // 锁定订单后，在生成唯一账单的事务中核销。
    BigDecimal redeem(String order, BigDecimal gross, long now) {
        if (gross.signum() == 0) return BigDecimal.ZERO;
        Discount best =
                db.query(
                        "SELECT c.id,c.amount,c.pay_percent FROM charge_owner_coupon c JOIN charge_order o ON"
                                + " o.owner_id=c.owner_id AND o.station_id=c.station_id WHERE"
                                + " o.order_no=? AND c.issued_ms<=o.ended_ms AND"
                                + " o.ended_ms<c.expires_ms AND c.minimum_amount<=? AND c.used_order IS"
                                + " NULL ORDER BY c.expires_ms,c.id FOR UPDATE",
                        rows -> {
                            Discount winner = null;
                            while (rows.next()) {
                                BigDecimal saving =
                                        savings(
                                                gross,
                                                rows.getBigDecimal("amount"),
                                                rows.getObject("pay_percent", Integer.class));
                                if (saving.signum() > 0
                                        && (winner == null || saving.compareTo(winner.amount) > 0))
                                    winner = new Discount(rows.getLong("id"), saving);
                            }
                            return winner;
                        },
                        order,
                        gross);
        if (best == null) return BigDecimal.ZERO;
        int updated =
                db.update(
                        "UPDATE charge_owner_coupon SET used_order=?,used_ms=? WHERE id=? AND"
                                + " used_order IS NULL",
                        order,
                        now,
                        best.id);
        if (updated != 1)
            throw new org.springframework.dao.ConcurrencyFailureException("优惠券核销状态已改变");
        return best.amount;
    }

    static BigDecimal savings(BigDecimal gross, BigDecimal faceValue, Integer payPercent) {
        if (payPercent == null) return gross.min(faceValue);
        BigDecimal payable =
                gross.multiply(BigDecimal.valueOf(payPercent))
                        .movePointLeft(2)
                        .setScale(2, RoundingMode.HALF_UP);
        return gross.subtract(payable);
    }

    private static class Discount {
        final long id;
        final BigDecimal amount;

        Discount(long id, BigDecimal amount) {
            this.id = id;
            this.amount = amount;
        }
    }
}
