package com.starcharge.server.admin;

import com.starcharge.server.admin.CouponCampaigns.Campaign;
import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LevelCouponBenefits {
    private static final String OFFER = "SELECT " + CouponCampaigns.COLUMNS
            + ",tier.name AS level_name,held.coupon_no,tier.min_growth <= ("
            + "SELECT COALESCE(SUM(e.growth_delta),0) FROM member_growth_entry e JOIN charge_order o"
            + " ON o.tenant_id=e.tenant_id AND o.order_no=e.order_no WHERE o.owner_id=? AND e.tenant_id=?"
            + ") AS eligible" + CouponCampaigns.TABLES
            + " JOIN member_level_definition tier ON tier.tenant_id=c.tenant_id AND tier.position_no=c.min_level_rank"
            + " AND tier.revision=(SELECT MAX(v.revision) FROM member_level_version v WHERE v.tenant_id=c.tenant_id)"
            + " LEFT JOIN charge_owner_coupon held ON held.campaign_id=c.id AND held.owner_id=?"
            + " WHERE c.tenant_id=? AND " + CouponCampaigns.VISIBLE
            + " AND c.closed=FALSE AND c.published_ms<=? AND c.claim_until_ms>?";
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;
    private final MembershipLevels levels;
    private final Clock clock;

    LevelCouponBenefits(JdbcTemplate db, AdminStationService stations, OperatorService operators, MembershipLevels levels, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
        this.levels = levels;
        this.clock = clock;
    }

    public enum OfferStatus { AVAILABLE, LEVEL_REQUIRED, CLAIMED, SOLD_OUT }

    public static class LevelOffer extends Campaign {
        public final String minLevelName;
        public final OfferStatus status;

        LevelOffer(ResultSet row) throws SQLException {
            super(row);
            minLevelName = row.getString("level_name");
            if (row.getString("coupon_no") != null) status = OfferStatus.CLAIMED;
            else if (remaining == 0) status = OfferStatus.SOLD_OUT;
            else status = row.getBoolean("eligible") ? OfferStatus.AVAILABLE : OfferStatus.LEVEL_REQUIRED;
        }
    }

    public static class LevelOfferPage {
        public final List<LevelOffer> items;
        @Schema(nullable = true)
        public final String nextBeforeId;

        LevelOfferPage(List<LevelOffer> rows, int size) {
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextBeforeId = more ? items.get(size - 1).id : null;
        }
    }

    private List<LevelOffer> offers(long owner, long tenant, long now, boolean exact, long bound, int limit) {
        return db.query(OFFER + (exact ? " AND c.id=?" : " AND c.id<=?") + " ORDER BY c.id DESC LIMIT ?",
                (row, index) -> new LevelOffer(row), owner, tenant, owner, tenant, now, now, bound, limit);
    }

    public LevelOfferPage list(long owner, long tenant, Long before, int size) {
        return new LevelOfferPage(offers(owner, tenant, clock.millis(), false, before == null ? Long.MAX_VALUE : before - 1, size + 1), size);
    }

    void requireEligible(long owner, long tenant, long campaign, long now) {
        List<LevelOffer> rows = offers(owner, tenant, now, true, campaign, 1);
        if (rows.isEmpty() || rows.get(0).status != OfferStatus.AVAILABLE)
            throw conflict("LEVEL_BENEFIT_UNAVAILABLE", "等级权益未开放或当前成长等级不足");
    }

    private static AdminProblem conflict(String code, String message) {
        return new AdminProblem(HttpStatus.CONFLICT, code, message);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Campaign configure(long actor, long station, long campaign, int expected, int guideRevision, int rank) {
        long tenant = stations.writable(actor, station).tenantId;
        String byStation = CouponCampaigns.VIEW + "c.station_id=? AND c.id=?";
        List<Campaign> rows = db.query(byStation + " FOR UPDATE", CouponCampaigns.CAMPAIGN, station, campaign);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        Campaign current = rows.get(0);
        if (current.benefitRevision != expected)
            throw conflict("BENEFIT_REVISION_CHANGED", "活动权益已被更新，请刷新后重新选择");
        Integer target = rank == 0 ? null : rank;
        if (target != null) {
            operators.requireOperator(actor, tenant);
            MembershipLevels.LevelGuide guide = levels.managed(actor, tenant);
            if (guide.revision != guideRevision || guide.atRank(rank) == null)
                throw conflict("LEVEL_GUIDE_CHANGED", "等级说明已变更或所选等级不存在，请刷新");
            if (!current.openAt(clock.millis()))
                throw conflict("COUPON_UNAVAILABLE", "站点或活动未开放、已截止或已领完");
        } else if (expected == 0) {
            throw conflict("NOT_LEVEL_BENEFIT", "普通活动没有可撤回的等级权益");
        }
        if (Objects.equals(current.minLevelRank, target)) return current;
        db.update("UPDATE charge_coupon_campaign SET min_level_rank=?,benefit_revision=benefit_revision+1 WHERE id=?", target, campaign);
        operators.audit(actor, tenant, station, target == null ? "COUPON_LEVEL_WITHDRAW" : "COUPON_LEVEL_ENABLE", null,
                "领券活动 #" + campaign + "；最低等级 " + rank + "；权益版本 " + (expected + 1));
        return db.queryForObject(byStation, CouponCampaigns.CAMPAIGN, station, campaign);
    }
}
