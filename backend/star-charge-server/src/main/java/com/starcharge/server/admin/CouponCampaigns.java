package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.starcharge.server.admin.CouponCampaignController.PublishCouponCampaign;
import com.starcharge.server.admin.CouponController.CouponType;

import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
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
public class CouponCampaigns {
    private static final long DAY_MS = 86400000L;
    private static final String VISIBLE =
            "t.enabled=TRUE AND s.published=TRUE AND s.operating_status='OPEN'";
    private static final String VIEW =
            "SELECT c.*,s.name AS station_name,t.name AS operator_name,("
                    + VISIBLE
                    + ") AS site_visible FROM charge_coupon_campaign c JOIN charge_station s ON"
                    + " s.id=c.station_id JOIN operator_tenant t ON t.id=c.tenant_id WHERE ";
    private static final RowMapper<Campaign> CAMPAIGN = (row, index) -> new Campaign(row);
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final ChargingCoupons coupons;
    private final Clock clock;

    CouponCampaigns(
            JdbcTemplate db, AdminStationService stations, ChargingCoupons coupons, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.coupons = coupons;
        this.clock = clock;
    }

    public static class Campaign {
        public final String id, stationId, stationName, operatorName, name;

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @Schema(type = "string", example = "1.00", nullable = true)
        public final BigDecimal amount;

        @JsonFormat(shape = JsonFormat.Shape.STRING)
        @Schema(type = "string", example = "5.00")
        public final BigDecimal minimumAmount;

        public final CouponType couponType;

        @Schema(nullable = true)
        public final Integer payPercent;

        public final int validDays, quantity, remaining;
        public final long publishedAt, claimUntil;
        public final boolean closed;
        private final boolean siteVisible;
        private final long tenantId;

        Campaign(ResultSet row) throws SQLException {
            id = row.getString("id");
            stationId = row.getString("station_id");
            stationName = row.getString("station_name");
            operatorName = row.getString("operator_name");
            name = row.getString("name");
            amount = row.getBigDecimal("amount");
            payPercent = row.getObject("pay_percent", Integer.class);
            couponType = CouponType.forPercent(payPercent);
            minimumAmount = row.getBigDecimal("minimum_amount");
            validDays = row.getInt("valid_days");
            quantity = row.getInt("quantity");
            remaining = row.getInt("remaining");
            publishedAt = row.getLong("published_ms");
            claimUntil = row.getLong("claim_until_ms");
            closed = row.getBoolean("closed");
            siteVisible = row.getBoolean("site_visible");
            tenantId = row.getLong("tenant_id");
        }

        boolean matches(PublishCouponCampaign body) {
            return name.equals(body.name.trim())
                    && body.matchesBenefit(amount, payPercent)
                    && minimumAmount.compareTo(body.minimumAmount) == 0
                    && quantity == body.quantity.intValueExact()
                    && validDays == body.validDays.intValueExact()
                    && claimUntil - publishedAt == body.claimDays.intValueExact() * DAY_MS;
        }
    }

    public static class CampaignPage {
        public final List<Campaign> items;

        @Schema(nullable = true)
        public final String nextBeforeId;

        CampaignPage(List<Campaign> rows, int size) {
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextBeforeId = more ? items.get(size - 1).id : null;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public CampaignPage managed(long actor, long station, Long before, int size) {
        if (!stations.canManage(actor, station)) throw AdminProblem.notFound();
        return new CampaignPage(
                db.query(
                        VIEW + "c.station_id=? AND c.id<? ORDER BY c.id DESC LIMIT ?",
                        CAMPAIGN,
                        station,
                        before == null ? Long.MAX_VALUE : before,
                        size + 1),
                size);
    }

    public CampaignPage available(long owner, Long before, int size) {
        long now = clock.millis();
        return new CampaignPage(
                db.query(
                        VIEW
                                + VISIBLE
                                + " AND c.closed=FALSE AND c.remaining>0 AND c.published_ms<=? AND"
                                + " c.claim_until_ms>? AND c.id<? AND NOT EXISTS (SELECT 1 FROM"
                                + " charge_owner_coupon held WHERE held.campaign_id=c.id AND"
                                + " held.owner_id=?) ORDER BY c.id DESC LIMIT ?",
                        CAMPAIGN,
                        now,
                        now,
                        before == null ? Long.MAX_VALUE : before,
                        owner,
                        size + 1),
                size);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Campaign publish(long actor, long station, PublishCouponCampaign body) {
        AdminStation site = stations.writable(actor, station);
        String byRequest = VIEW + "c.station_id=? AND c.published_by=? AND c.request_id=?";
        String request = body.requestId.toString();
        List<Campaign> prior = db.query(byRequest, CAMPAIGN, station, actor, request);
        if (!prior.isEmpty()) {
            Campaign original = prior.get(0);
            if (!original.matches(body))
                throw new AdminProblem(
                        HttpStatus.CONFLICT, "COUPON_REQUEST_REUSED", "请求编号已用于另一项领券活动");
            return original;
        }
        long now = clock.millis();
        int quantity = body.quantity.intValueExact();
        db.update(
                "INSERT INTO"
                        + " charge_coupon_campaign(tenant_id,station_id,published_by,request_id,name,amount,pay_percent,minimum_amount,valid_days,quantity,remaining,published_ms,claim_until_ms)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                site.tenantId,
                station,
                actor,
                request,
                body.name.trim(),
                body.amount,
                body.payPercent,
                body.minimumAmount,
                body.validDays.intValueExact(),
                quantity,
                quantity,
                now,
                now + body.claimDays.intValueExact() * DAY_MS);
        Campaign created = db.queryForObject(byRequest, CAMPAIGN, station, actor, request);
        audit(actor, created, "COUPON_CAMPAIGN_PUBLISH");
        return created;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Campaign close(long actor, long station, long campaignId) {
        if (!stations.canManage(actor, station)) throw AdminProblem.notFound();
        int changed =
                db.update(
                        "UPDATE charge_coupon_campaign SET closed=TRUE WHERE station_id=? AND id=?"
                            + " AND closed=FALSE",
                        station,
                        campaignId);
        List<Campaign> rows =
                db.query(VIEW + "c.station_id=? AND c.id=?", CAMPAIGN, station, campaignId);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        if (changed == 1) audit(actor, rows.get(0), "COUPON_CAMPAIGN_CLOSE");
        return rows.get(0);
    }

    private void audit(long actor, Campaign campaign, String operation) {
        db.update(
                "INSERT INTO sys_operation_log(admin_id,tenant_id,station_id,operation,reason)"
                    + " VALUES(?,?,?,?,?)",
                actor,
                campaign.tenantId,
                campaign.stationId,
                operation,
                "领券活动 #" + campaign.id);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ChargingCoupons.Coupon claim(long owner, long campaignId) {
        if (db.queryForList(
                        "SELECT id FROM charge_coupon_campaign WHERE id=? FOR UPDATE",
                        Long.class,
                        campaignId)
                .isEmpty()) throw AdminProblem.notFound();
        long now = clock.millis();
        ChargingCoupons.Coupon original = coupons.claimed(owner, campaignId, now);
        if (original != null) return original;
        Campaign campaign = db.queryForObject(VIEW + "c.id=?", CAMPAIGN, campaignId);
        if (!campaign.siteVisible) throw AdminProblem.notFound();
        if (campaign.closed
                || now < campaign.publishedAt
                || now >= campaign.claimUntil
                || campaign.remaining == 0)
            throw new AdminProblem(HttpStatus.CONFLICT, "COUPON_UNAVAILABLE", "活动已停止、已领完或不在领取期内");
        db.update("UPDATE charge_coupon_campaign SET remaining=remaining-1 WHERE id=?", campaignId);
        db.update(
                "INSERT INTO"
                        + " charge_owner_coupon(coupon_no,station_id,owner_id,campaign_id,name,amount,pay_percent,minimum_amount,issued_ms,expires_ms)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),
                campaign.stationId,
                owner,
                campaignId,
                campaign.name,
                campaign.amount,
                campaign.payPercent,
                campaign.minimumAmount,
                now,
                now + campaign.validDays * DAY_MS);
        return coupons.claimed(owner, campaignId, now);
    }
}
