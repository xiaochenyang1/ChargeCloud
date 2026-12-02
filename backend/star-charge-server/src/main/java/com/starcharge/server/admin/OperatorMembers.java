package com.starcharge.server.admin;

import com.starcharge.server.admin.AdminChargingOrders.AdminChargingOrderPage;
import com.starcharge.server.admin.MembershipLevels.LevelDefinition;
import com.starcharge.server.admin.MembershipLevels.LevelGuide;
import com.starcharge.server.admin.OperatorMemberActivity.MemberActivityPage;
import com.starcharge.server.owner.OwnerPoints;
import com.starcharge.server.owner.OwnerPoints.PointPage;
import com.starcharge.server.owner.OwnerWallet;
import com.starcharge.server.owner.OwnerWallet.MemberSpending;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigInteger;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorMembers {
    private static String activity(boolean singleOwner) {
        String bound = singleOwner ? "=:owner" : ">:afterId";
        return "SELECT orders.owner_id, entry.growth_delta AS delta FROM charge_order orders"
                + " LEFT JOIN member_growth_entry entry ON entry.tenant_id=orders.tenant_id AND entry.order_no=orders.order_no"
                + " WHERE orders.tenant_id=:tenant AND orders.owner_id"
                + bound
                + " UNION ALL SELECT owner_id,0 FROM member_purchase WHERE tenant_id=:tenant AND owner_id"
                + bound
                + " UNION ALL SELECT coupon.owner_id,0 FROM charge_owner_coupon coupon"
                + " JOIN charge_station station ON station.id=coupon.station_id WHERE station.tenant_id=:tenant AND coupon.owner_id"
                + bound;
    }

    private static String roster(boolean singleOwner) {
        return "SELECT roster.owner_id,CONCAT(LEFT(owner.phone,3),'****',RIGHT(owner.phone,4)) AS masked_phone,roster.balance"
                + " FROM (SELECT activity.owner_id,COALESCE(SUM(activity.delta),0) AS balance FROM ("
                + activity(singleOwner)
                + ") activity GROUP BY activity.owner_id) roster JOIN charge_owner owner ON owner.id=roster.owner_id";
    }

    private final OperatorService operators;
    private final MembershipLevels levels;
    private final OwnerWallet wallet;
    private final AdminChargingOrders orders;
    private final ChargingCoupons coupons;
    private final OwnerPoints points;
    private final OperatorMemberActivity timeline;
    private final NamedParameterJdbcTemplate db;

    OperatorMembers(
            OperatorService operators,
            MembershipLevels levels,
            OwnerWallet wallet,
            AdminChargingOrders orders,
            ChargingCoupons coupons,
            OwnerPoints points,
            OperatorMemberActivity timeline,
            NamedParameterJdbcTemplate db) {
        this.operators = operators;
        this.levels = levels;
        this.wallet = wallet;
        this.orders = orders;
        this.coupons = coupons;
        this.points = points;
        this.timeline = timeline;
        this.db = db;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberSpending spending(long actor, long tenant, long owner) {
        requireMember(actor, tenant, owner);
        return wallet.spending(owner, tenant);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChargingCoupons.Page coupons(long actor, long tenant, long owner, Long beforeId, int size) {
        requireMember(actor, tenant, owner);
        return coupons.listForTenant(owner, tenant, beforeId, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PointPage points(long actor, long tenant, long owner, Long beforeId, int size) {
        requireMember(actor, tenant, owner);
        return points.listForTenant(owner, tenant, beforeId, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberActivityPage activity(long actor, long tenant, long owner, String cursor, int size) {
        requireMember(actor, tenant, owner);
        return timeline.list(tenant, owner, cursor, size);
    }

    private void requireMember(long actor, long tenant, long owner) {
        operators.managedName(actor, tenant, false);
        if (db.queryForList(
                        "SELECT 1 FROM (" + activity(true) + ") activity LIMIT 1",
                        new MapSqlParameterSource("tenant", tenant).addValue("owner", owner),
                        Integer.class)
                .isEmpty()) throw AdminProblem.notFound();
    }

    public static class DirectoryMember {
        public final String ownerId, maskedPhone, balance;

        @Schema(nullable = true, description = "当前说明中的等级序号；未发布或已撤回时为 null")
        public final Integer levelRank;

        DirectoryMember(String ownerId, String maskedPhone, BigInteger growth, LevelGuide guide) {
            this.ownerId = ownerId;
            this.maskedPhone = maskedPhone;
            this.balance = growth.toString();
            LevelDefinition level = guide.levelFor(growth);
            levelRank = level == null ? null : level.rank;
        }
    }

    public static class MemberDirectoryPage {
        public final LevelGuide guide;
        public final List<DirectoryMember> items;

        @Schema(nullable = true)
        public final String nextAfterId;

        MemberDirectoryPage(LevelGuide guide, List<DirectoryMember> rows, int size) {
            this.guide = guide;
            boolean more = rows.size() > size;
            items = more ? rows.subList(0, size) : rows;
            nextAfterId = more ? items.get(size - 1).ownerId : null;
        }
    }

    public static class OperatorMemberProfile {
        public final String tenantId, operatorName;
        public final DirectoryMember member;
        @Schema(nullable = true, description = "本运营商当前成长等级名称；未判级时为空")
        public final String levelName;
        public final MemberSpending spending;
        public final AdminChargingOrderPage orders;

        OperatorMemberProfile(LevelGuide guide, DirectoryMember member, MemberSpending spending, AdminChargingOrderPage orders) {
            tenantId = guide.tenantId;
            operatorName = guide.operatorName;
            this.member = member;
            LevelDefinition level = member.levelRank == null ? null : guide.atRank(member.levelRank);
            levelName = level == null ? null : level.name;
            this.spending = spending;
            this.orders = orders;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperatorMemberProfile profile(long actor, long tenant, long owner, Long beforeId, int size) {
        LevelGuide guide = levels.managed(actor, tenant);
        DirectoryMember member = db.query(roster(true), new MapSqlParameterSource("tenant", tenant).addValue("owner", owner),
                        (row, index) -> directoryMember(row, guide)).stream().findFirst().orElseThrow(AdminProblem::notFound);
        return new OperatorMemberProfile(guide, member, wallet.spending(owner, tenant),
                orders.memberOrders(actor, tenant, owner, beforeId, size));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberDirectoryPage list(
            long actor, long tenant, Integer rank, Integer revision, long afterId, int size) {
        LevelGuide guide = levels.managed(actor, tenant);
        if (revision != null && revision != guide.revision)
            throw new AdminProblem(
                    HttpStatus.CONFLICT, "MEMBER_DIRECTORY_REVISION_CHANGED", "等级说明已更新，请重新读取名单");
        MapSqlParameterSource args =
                new MapSqlParameterSource("tenant", tenant)
                        .addValue("afterId", afterId)
                        .addValue("fetch", size + 1);
        String filter = "";
        if (rank != null) {
            LevelDefinition selected = guide.atRank(rank);
            if (rank == 0 ? !guide.levels.isEmpty() : selected == null)
                return new MemberDirectoryPage(guide, Collections.emptyList(), size);
            if (selected != null) {
                filter = " WHERE roster.balance>=:lower";
                args.addValue("lower", selected.minGrowth);
                LevelDefinition next = guide.atRank(rank + 1);
                if (next != null) {
                    filter += " AND roster.balance<:upper";
                    args.addValue("upper", next.minGrowth);
                }
            }
        }
        List<DirectoryMember> rows =
                db.query(roster(false) + filter + " ORDER BY roster.owner_id LIMIT :fetch", args,
                        (row, index) -> directoryMember(row, guide));
        return new MemberDirectoryPage(guide, rows, size);
    }

    private static DirectoryMember directoryMember(ResultSet row, LevelGuide guide) throws SQLException {
        return new DirectoryMember(row.getString("owner_id"), row.getString("masked_phone"),
                row.getBigDecimal("balance").toBigIntegerExact(), guide);
    }
}
