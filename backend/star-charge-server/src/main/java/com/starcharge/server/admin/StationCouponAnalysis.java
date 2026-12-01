package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StationCouponAnalysis {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final String SOURCE = "CASE WHEN c.membership_purchase_no IS NOT NULL THEN 'MEMBERSHIP_GIFT'"
            + " WHEN c.campaign_id IS NOT NULL THEN 'CAMPAIGN' ELSE 'MANUAL' END";
    static final String BASIS = "北京时间：发放按到账日，核销按出账核销日。活动含公开与等级领取。"
            + "期内发券核销率仅以区间内到账的券为分母，统计至所选结束日。优惠取原账单，不因退款冲减。";
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;

    StationCouponAnalysis(JdbcTemplate db, AdminStationService stations, OperatorService operators) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
    }

    public enum CouponSource {
        MANUAL("人工发券"), CAMPAIGN("活动领取（含等级）"), MEMBERSHIP_GIFT("会员套餐赠券");

        final String label;
        CouponSource(String label) { this.label = label; }
    }

    public static class CouponFigures {
        @Schema(description = "区间内到账券数，含主动领取、人工发放及套餐赠送")
        public long issuedCount;
        @Schema(description = "区间内出账核销券数，可包含区间前发放的券")
        public long redeemedCount;
        @Schema(description = "本行到账券中，截至所选结束日已核销的张数")
        public long issuedRedeemedCount;
        BigDecimal discount = BigDecimal.ZERO.setScale(2);

        @Schema(description = "出账核销券对应的账单原优惠合计（元），不因退款冲减")
        public String getDiscountAmount() { return discount.toPlainString(); }

        @Schema(description = "本行到账券截至所选结束日的核销百分比，四舍五入到两位；无发放时为 null", nullable = true)
        public String getIssuedRedemptionPercent() {
            return issuedCount == 0 ? null : BigDecimal.valueOf(issuedRedeemedCount).movePointRight(2)
                    .divide(BigDecimal.valueOf(issuedCount), 2, RoundingMode.HALF_UP).toPlainString();
        }

        void add(long issued, long redeemed, long issuedRedeemed, BigDecimal discount) {
            issuedCount += issued;
            redeemedCount += redeemed;
            issuedRedeemedCount += issuedRedeemed;
            this.discount = this.discount.add(discount);
        }
    }

    public static class CouponSourceFigures extends CouponFigures {
        public final CouponSource source;

        CouponSourceFigures(CouponSource source) { this.source = source; }
    }

    public static class CouponAnalysisDay extends CouponFigures {
        public final LocalDate day;

        CouponAnalysisDay(LocalDate day) { this.day = day; }
    }

    public static class StationCouponReport {
        public final String stationId, stationName;
        public final LocalDate from, to;
        public final CouponFigures total = new CouponFigures();
        public final List<CouponSourceFigures> sources = new ArrayList<>();
        public final List<CouponAnalysisDay> days = new ArrayList<>();

        StationCouponReport(AdminStation station, LocalDate from, LocalDate to) {
            stationId = Long.toString(station.getId());
            stationName = station.getName();
            this.from = from;
            this.to = to;
            for (CouponSource source : CouponSource.values()) sources.add(new CouponSourceFigures(source));
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new CouponAnalysisDay(day));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public StationCouponReport report(long actor, long stationId, LocalDate from, LocalDate to) {
        return summarize(stations.equipmentStation(actor, stationId, false), from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long stationId, LocalDate from, LocalDate to) {
        AdminStation station = stations.equipmentStation(actor, stationId, false);
        byte[] file = StationCouponWorkbook.write(summarize(station, from, to));
        operators.audit(actor, station.tenantId, stationId, "STATION_COUPON_ANALYSIS_EXPORT", null, from + " ~ " + to);
        return file;
    }

    private StationCouponReport summarize(AdminStation station, LocalDate from, LocalDate to) {
        StationOperations.validateRange(from, to);
        StationCouponReport report = new StationCouponReport(station, from, to);
        collect(report, station.getId(), true);
        collect(report, station.getId(), false);
        return report;
    }

    private void collect(StationCouponReport report, long stationId, boolean issuance) {
        String timestamp = issuance ? "c.issued_ms" : "c.used_ms";
        List<Object> parameters = new ArrayList<>();
        int last = report.days.size() - 1;
        StringBuilder bucket = new StringBuilder(last == 0 ? "0" : "CASE");
        for (int index = 0; index < last; index++) {
            bucket.append(" WHEN ").append(timestamp).append("<? THEN ").append(index);
            parameters.add(midnight(report.days.get(index + 1).day));
        }
        if (last > 0) bucket.append(" ELSE ").append(last).append(" END");
        long end = midnight(report.to.plusDays(1));
        if (issuance) parameters.add(end);
        parameters.add(stationId);
        parameters.add(midnight(report.from));
        parameters.add(end);

        String measure = issuance ? "SUM(CASE WHEN c.used_ms<? THEN 1 ELSE 0 END)"
                : "COALESCE(SUM(b.discount_amount),0)";
        String bills = issuance ? "" : " LEFT JOIN charge_bill b ON b.order_no=c.used_order";
        db.query("SELECT " + bucket + " AS activity_day," + SOURCE + " AS coupon_source,COUNT(*)," + measure
                        + " FROM charge_owner_coupon c" + bills + " WHERE c.station_id=? AND " + timestamp
                        + ">=? AND " + timestamp + "<? GROUP BY activity_day,coupon_source", row -> {
            CouponSource source = CouponSource.valueOf(row.getString(2));
            long count = row.getLong(3);
            long issued = issuance ? count : 0;
            long redeemed = issuance ? 0 : count;
            long issuedRedeemed = issuance ? row.getLong(4) : 0;
            BigDecimal discount = issuance ? BigDecimal.ZERO : row.getBigDecimal(4);
            report.total.add(issued, redeemed, issuedRedeemed, discount);
            report.days.get(row.getInt(1)).add(issued, redeemed, issuedRedeemed, discount);
            report.sources.get(source.ordinal()).add(issued, redeemed, issuedRedeemed, discount);
        }, parameters.toArray());
    }

    private static long midnight(LocalDate day) { return day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }
}
