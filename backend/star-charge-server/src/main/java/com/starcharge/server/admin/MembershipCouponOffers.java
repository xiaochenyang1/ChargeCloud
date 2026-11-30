package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.starcharge.server.admin.CouponController.CouponBenefitTerms;
import com.starcharge.server.admin.CouponController.CouponType;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.*;
import java.util.*;
import javax.validation.constraints.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MembershipCouponOffers {
    public static final String COLUMNS =
            ",g.id AS offer_id,g.station_id AS offer_station_id,g.station_name AS offer_station_name,"
                    + "g.name AS offer_name,g.amount AS offer_amount,g.pay_percent AS offer_percent,g.minimum_amount AS offer_minimum,g.valid_days AS offer_days";
    public static final String JOIN = " LEFT JOIN member_coupon_offer g ON g.id=p.gift_coupon_id ";
    public static final String SELLABLE =
            " (p.gift_coupon_id IS NULL OR EXISTS (SELECT 1 FROM member_coupon_offer offer JOIN charge_station station ON station.id=offer.station_id"
                    + " WHERE offer.id=p.gift_coupon_id AND station.published=TRUE AND station.operating_status='OPEN')) ";
    private final JdbcTemplate db;

    MembershipCouponOffers(JdbcTemplate db) {
        this.db = db;
    }

    public static class GiftCouponTerms extends CouponBenefitTerms {
        @NotNull
        @Min(1)
        @Max(Long.MAX_VALUE)
        @Digits(integer = 19, fraction = 0)
        @Schema(type = "string", example = "1", description = "本运营商已发布且营业的站点 ID")
        public BigDecimal stationId;

        @NotNull
        @Min(1)
        @Max(3650)
        @Digits(integer = 4, fraction = 0)
        @Schema(type = "integer", description = "自购买单首次确认实付起计算")
        public BigDecimal validDays;

        public BigDecimal getStationId() {
            return stationId;
        }

        public BigDecimal getValidDays() {
            return validDays;
        }

        public String getName() {
            return name;
        }

        public CouponType getCouponType() {
            return couponType;
        }

        public BigDecimal getAmount() {
            return amount;
        }

        public BigDecimal getPayPercent() {
            return payPercent;
        }

        public BigDecimal getMinimumAmount() {
            return minimumAmount;
        }
    }

    public static class GiftCoupon {
        final long id;
        public final String stationId, stationName, name;
        public final CouponType couponType;

        @Schema(nullable = true)
        public final Integer payPercent;

        @Schema(type = "string", nullable = true)
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public final BigDecimal amount;

        @Schema(type = "string")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public final BigDecimal minimumAmount;

        public final int validDays;

        private GiftCoupon(ResultSet row) throws SQLException {
            id = row.getLong("offer_id");
            stationId = row.getString("offer_station_id");
            stationName = row.getString("offer_station_name");
            name = row.getString("offer_name");
            amount = row.getBigDecimal("offer_amount");
            payPercent = row.getObject("offer_percent", Integer.class);
            couponType = CouponType.forPercent(payPercent);
            minimumAmount = row.getBigDecimal("offer_minimum");
            validDays = row.getInt("offer_days");
        }
    }

    public static GiftCoupon read(ResultSet row) throws SQLException {
        return row.getObject("offer_id") == null ? null : new GiftCoupon(row);
    }

    static boolean matches(GiftCouponTerms terms, GiftCoupon saved) {
        if (terms == null || saved == null) return terms == null && saved == null;
        return saved.stationId.equals(Long.toString(terms.stationId.longValueExact()))
                && saved.name.equals(terms.name.trim())
                && terms.matchesBenefit(saved.amount, saved.payPercent)
                && saved.minimumAmount.compareTo(terms.minimumAmount) == 0
                && saved.validDays == terms.validDays.intValueExact();
    }

    Long freeze(long tenant, GiftCouponTerms terms) {
        if (terms == null) return null;
        long station = terms.stationId.longValueExact();
        List<String> names =
                db.queryForList(
                        "SELECT name FROM charge_station WHERE tenant_id=? AND id=? AND published=TRUE AND operating_status='OPEN' FOR UPDATE",
                        String.class,
                        tenant,
                        station);
        if (names.isEmpty())
            throw new AdminProblem(
                    HttpStatus.NOT_FOUND,
                    "COUPON_STATION_UNAVAILABLE",
                    "赠券站点不可选，请重新选择本运营商已发布且营业的站点");
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        db.update(
                connection -> {
                    PreparedStatement insert =
                            connection.prepareStatement(
                                    "INSERT INTO member_coupon_offer(tenant_id,station_id,station_name,name,amount,pay_percent,minimum_amount,valid_days) VALUES(?,?,?,?,?,?,?,?)",
                                    new String[] {"id"});
                    insert.setLong(1, tenant);
                    insert.setLong(2, station);
                    insert.setString(3, names.get(0));
                    insert.setString(4, terms.name.trim());
                    insert.setBigDecimal(5, terms.amount);
                    insert.setObject(
                            6,
                            terms.payPercent == null ? null : terms.payPercent.intValueExact(),
                            Types.INTEGER);
                    insert.setBigDecimal(7, terms.minimumAmount);
                    insert.setInt(8, terms.validDays.intValueExact());
                    return insert;
                },
                key);
        return key.getKey().longValue();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void issue(String purchaseNo, long owner, GiftCoupon gift, long paidAt) {
        db.update(
                "INSERT INTO charge_owner_coupon(coupon_no,owner_id,station_id,membership_purchase_no,gift_coupon_id,name,amount,pay_percent,minimum_amount,issued_ms,expires_ms) VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(),
                owner,
                Long.parseLong(gift.stationId),
                purchaseNo,
                gift.id,
                gift.name,
                gift.amount,
                gift.payPercent,
                gift.minimumAmount,
                paidAt,
                Math.addExact(paidAt, gift.validDays * 86400000L));
    }
}
