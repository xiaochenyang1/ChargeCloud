package com.starcharge.server.payment;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.MembershipCouponOffers;
import com.starcharge.server.admin.MembershipCouponOffers.GiftCoupon;
import com.starcharge.server.admin.OperatorService;

import io.swagger.v3.oas.annotations.media.Schema;

import org.slf4j.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;

import javax.validation.constraints.*;

@Service
public class MembershipPurchases {
    private static final Logger log = LoggerFactory.getLogger(MembershipPurchases.class);
    private static final String SELECT =
            "SELECT p.*,t.name AS operator_name"
                    + MembershipCouponOffers.COLUMNS
                    + " FROM member_purchase p JOIN operator_tenant t ON t.id=p.tenant_id"
                    + MembershipCouponOffers.JOIN;
    private static final long WINDOW = Duration.ofMinutes(15).toMillis();
    private final JdbcTemplate db;
    private final Clock clock;
    private final AlipaySandbox channel;

    private final OperatorService operators;
    private final MembershipCouponOffers offers;

    MembershipPurchases(
            JdbcTemplate db,
            Clock clock,
            AlipaySandbox channel,
            OperatorService operators,
            MembershipCouponOffers offers) {
        this.offers = offers;
        this.operators = operators;
        this.db = db;
        this.clock = clock;
        this.channel = channel;
    }

    public static class PurchaseRequest {
        @NotNull
        @Min(1)
        public Long planId;

        @NotNull
        @Min(1)
        public Integer expectedRevision;

        @NotNull
        @Pattern(regexp = "[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")
        public String requestId;
    }

    public static class MemberPurchase {
        public final String purchaseNo, tenantId, operatorName, planId, planName, benefits;

        @Schema(allowableValues = {"CREATED", "PENDING", "PAID", "CLOSED"})
        public final String state;

        @Schema(type = "string", example = "19.90", description = "下单时的套餐价格，人民币元")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public final BigDecimal price;

        public final int planRevision, durationDays;

        @Schema(description = "购买时锁定的固定赠分；开通、续费均在该单首次实付入账时发放")
        public final int giftPoints;

        @Schema(nullable = true, description = "购买时锁定的赠券条款；仅首次确认实付时发券")
        public final GiftCoupon giftCoupon;

        public final long createdAt;
        @Schema(nullable = true)
        public final Long paidAt, startsAt, endsAt;

        @Schema(nullable = true)
        public final String tradeNo;

        final long id, ownerId, checkoutUntil;
        final String appId, sellerId;

        MemberPurchase(ResultSet rs, int row) throws SQLException {
            id = rs.getLong("id");
            ownerId = rs.getLong("owner_id");
            purchaseNo = rs.getString("purchase_no");
            tenantId = rs.getString("tenant_id");
            operatorName = rs.getString("operator_name");
            planId = rs.getString("plan_id");
            planName = rs.getString("plan_name");
            planRevision = rs.getInt("plan_revision");
            benefits = rs.getString("benefits");
            durationDays = rs.getInt("duration_days");
            giftPoints = rs.getInt("gift_points");
            giftCoupon = MembershipCouponOffers.read(rs);
            price = rs.getBigDecimal("price");
            state = rs.getString("state");
            createdAt = rs.getLong("created_ms");
            paidAt = rs.getObject("recorded_ms", Long.class);
            startsAt = rs.getObject("starts_ms", Long.class);
            endsAt = rs.getObject("ends_ms", Long.class);
            tradeNo = rs.getString("trade_no");
            appId = rs.getString("app_id");
            sellerId = rs.getString("seller_id");
            checkoutUntil = rs.getLong("checkout_until_ms");
        }
    }

    public static class CurrentMembership {
        public final String tenantId, operatorName, planName, benefits;
        public final long benefitEndsAt, memberUntil;

        CurrentMembership(ResultSet rs, int row) throws SQLException {
            tenantId = rs.getString("tenant_id");
            operatorName = rs.getString("operator_name");
            planName = rs.getString("plan_name");
            benefits = rs.getString("benefits");
            benefitEndsAt = rs.getLong("ends_ms");
            memberUntil = rs.getLong("member_until");
        }
    }

    public static class MembershipHistory {
        public List<CurrentMembership> memberships;
        public List<MemberPurchase> items;

        @Schema(nullable = true)
        public String nextBeforeId;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MembershipHistory history(long owner, Long beforeId, int size) {
        MembershipHistory page = new MembershipHistory();
        long now = clock.millis();
        page.memberships =
                db.query(
                        "SELECT p.tenant_id,t.name AS"
                            + " operator_name,p.plan_name,p.benefits,p.ends_ms,(SELECT"
                            + " MAX(q.ends_ms) FROM member_purchase q WHERE q.owner_id=p.owner_id"
                            + " AND q.tenant_id=p.tenant_id AND q.state='PAID') AS member_until"
                            + " FROM member_purchase p JOIN operator_tenant t ON t.id=p.tenant_id"
                            + " WHERE p.owner_id=? AND p.state='PAID' AND p.starts_ms<=? AND"
                            + " p.ends_ms>? ORDER BY p.tenant_id",
                        CurrentMembership::new,
                        owner,
                        now,
                        now);
        page.items =
                db.query(
                        SELECT + "WHERE p.owner_id=? AND p.id<=? ORDER BY p.id DESC LIMIT ?",
                        MemberPurchase::new,
                        owner,
                        beforeId == null ? Long.MAX_VALUE : beforeId - 1,
                        size + 1);
        if (page.items.size() > size) {
            page.items.remove(size);
            page.nextBeforeId = String.valueOf(page.items.get(size - 1).id);
        }
        return page;
    }

    private void lockOwner(long owner) {
        db.queryForObject("SELECT id FROM charge_owner WHERE id=? FOR UPDATE", Long.class, owner);
    }

    public MemberPurchase detail(long owner, String number) {
        List<MemberPurchase> rows =
                db.query(
                        SELECT + "WHERE p.owner_id=? AND p.purchase_no=?",
                        MemberPurchase::new,
                        owner,
                        number);
        return requireMatch(rows, number);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberPurchase operatorDetail(long actor, long tenant, String number) {
        if (operators.access(actor).managedOperators.stream()
                .noneMatch(o -> o.id.equals(String.valueOf(tenant)))) throw missingPurchase();
        return requireMatch(
                db.query(
                        SELECT + "WHERE p.tenant_id=? AND p.purchase_no=?",
                        MemberPurchase::new,
                        tenant,
                        number),
                number);
    }

    private static AdminProblem missingPurchase() {
        return new AdminProblem(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "会员购买单不存在或未获授权");
    }

    private static MemberPurchase requireMatch(List<MemberPurchase> rows, String number) {
        if (rows.isEmpty() || !number.equals(rows.get(0).purchaseNo)) throw missingPurchase();
        return rows.get(0);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MemberPurchase create(long owner, PurchaseRequest request) {
        lockOwner(owner);
        String key = request.requestId.toLowerCase(Locale.ROOT);
        List<MemberPurchase> previous =
                db.query(
                        SELECT + "WHERE p.owner_id=? AND p.request_id=?",
                        MemberPurchase::new,
                        owner,
                        key);
        if (!previous.isEmpty()) {
            MemberPurchase p = previous.get(0);
            if (!p.planId.equals(request.planId.toString())
                    || p.planRevision != request.expectedRevision)
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "PURCHASE_REQUEST_REUSED", "该请求号已用于其他套餐或版本");
            return p;
        }
        String number = "M" + UUID.randomUUID().toString().replace("-", "");
        int saved =
                db.update(
                        "INSERT INTO"
                                + " member_purchase(purchase_no,owner_id,request_id,created_ms,tenant_id,plan_id,plan_revision,plan_name,price,duration_days,benefits,gift_points,gift_coupon_id)"
                                + " SELECT"
                                + " ?,?,?,?,p.tenant_id,p.id,p.revision,p.name,p.price,p.duration_days,p.benefits,p.gift_points,p.gift_coupon_id"
                                + " FROM member_plan p JOIN operator_tenant t ON t.id=p.tenant_id WHERE"
                                + " p.id=? AND p.revision=? AND p.published=TRUE AND t.enabled=TRUE AND "
                                + MembershipCouponOffers.SELLABLE,
                        number,
                        owner,
                        key,
                        clock.millis(),
                        request.planId,
                        request.expectedRevision);
        if (saved != 1)
            throw new AdminProblem(HttpStatus.CONFLICT, "PLAN_CHANGED", "套餐已变更或下架，请刷新后重新选择");
        log.info("已创建会员购买单 {}", number);
        return detail(owner, number);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MemberPurchase prepare(long owner, String number) {
        lockOwner(owner);
        MemberPurchase p = detail(owner, number);
        if (!"CREATED".equals(p.state)) return p;
        channel.requireConfigured();
        long until = clock.millis() + WINDOW;
        db.update(
                "UPDATE member_purchase SET"
                    + " state='PENDING',app_id=?,seller_id=?,checkout_until_ms=?,next_check_ms=?"
                    + " WHERE id=?",
                channel.appId,
                channel.sellerId,
                until,
                until,
                p.id);
        log.info("会员购买单待付款 {}", number);
        return detail(owner, number);
    }

    public MemberPurchase renewCheckout(MemberPurchase p) {
        long until = clock.millis() + WINDOW;
        db.update(
                "UPDATE member_purchase SET checkout_until_ms=?,next_check_ms=? WHERE id=? AND"
                    + " state='PENDING' AND checkout_until_ms=?",
                until,
                until,
                p.id,
                p.checkoutUntil);
        return detail(p.ownerId, p.purchaseNo);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public MemberPurchase apply(AlipaySandbox.Trade trade) {
        List<Long> owners =
                db.queryForList(
                        "SELECT owner_id FROM member_purchase WHERE purchase_no=?",
                        Long.class,
                        trade.paymentNo);
        if (owners.isEmpty()) throw AlipaySandbox.invalid();
        long owner = owners.get(0);
        // Different purchases for the same owner must see the last committed end date before
        // extending it.
        lockOwner(owner);
        MemberPurchase p = detail(owner, trade.paymentNo);
        channel.merchant(p.appId, p.sellerId);
        if (p.price.compareTo(trade.amount) != 0
                || trade.tradeNo == null
                || !trade.tradeNo.matches("[0-9]{1,64}")) throw AlipaySandbox.invalid();
        boolean paid = "TRADE_SUCCESS".equals(trade.state) || "TRADE_FINISHED".equals(trade.state);
        boolean closed = "TRADE_CLOSED".equals(trade.state);
        if (!paid && !closed && !"WAIT_BUYER_PAY".equals(trade.state))
            throw AlipaySandbox.invalid();
        if ("PAID".equals(p.state)) {
            if (!trade.tradeNo.equals(p.tradeNo)) throw AlipaySandbox.invalid();
            if (paid && trade.channelMs != null)
                db.update(
                        "UPDATE member_purchase SET channel_ms=? WHERE id=? AND channel_ms IS NULL",
                        trade.channelMs,
                        p.id);
            return p;
        }
        if ("CLOSED".equals(p.state) && !paid) return p;
        if (!"PENDING".equals(p.state)) throw AlipaySandbox.invalid();
        if (!paid && !closed) return p;
        long now = clock.millis();
        if (closed) {
            db.update(
                    "UPDATE member_purchase SET state='CLOSED',next_check_ms=NULL WHERE id=?",
                    p.id);
            log.info("已关闭会员购买单 {}", p.purchaseNo);
        } else {
            Long previousEnd =
                    db.queryForObject(
                            "SELECT MAX(ends_ms) FROM member_purchase WHERE owner_id=? AND"
                                + " tenant_id=? AND state='PAID'",
                            Long.class,
                            owner,
                            p.tenantId);
            long start = previousEnd == null ? now : Math.max(now, previousEnd);
            long end = Math.addExact(start, Duration.ofDays(p.durationDays).toMillis());
            db.update(
                    "UPDATE member_purchase SET"
                        + " state='PAID',trade_no=?,recorded_ms=?,channel_ms=?,starts_ms=?,ends_ms=?,next_check_ms=NULL"
                        + " WHERE id=?",
                    trade.tradeNo,
                    now,
                    trade.channelMs,
                    start,
                    end,
                    p.id);
            if (p.giftPoints > 0) {
                db.update(
                        "INSERT INTO member_point_entry(purchase_id,gift_purchase_id,points_delta,recorded_ms) VALUES(?,?,?,?)",
                        p.id,
                        p.id,
                        p.giftPoints,
                        now);
            }
            if (p.giftCoupon != null) offers.issue(p.purchaseNo, owner, p.giftCoupon, now);
            log.info(
                    "会员购买单已入账并发放权益 {}，期间 {} 至 {}，赠送 {} 分、{} 张站点券",
                    p.purchaseNo,
                    start,
                    end,
                    p.giftPoints,
                    p.giftCoupon == null ? 0 : 1);
        }
        return detail(owner, p.purchaseNo);
    }

    List<MemberPurchase> due(long now) {
        return db.query(
                SELECT
                        + "WHERE p.state='PENDING' AND p.next_check_ms<=? ORDER BY"
                        + " p.next_check_ms,p.id LIMIT 16",
                MemberPurchase::new,
                now);
    }

    boolean defer(MemberPurchase p, long now) {
        long delay =
                Math.min(
                        Duration.ofDays(1).toMillis(),
                        Math.max(Duration.ofMinutes(2).toMillis(), (now - p.checkoutUntil) / 4));
        return db.update(
                        "UPDATE member_purchase SET next_check_ms=? WHERE id=? AND state='PENDING'"
                            + " AND next_check_ms<=?",
                        now + delay,
                        p.id,
                        now)
                == 1;
    }
}
