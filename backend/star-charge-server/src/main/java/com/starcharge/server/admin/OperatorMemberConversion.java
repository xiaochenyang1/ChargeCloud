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
public class OperatorMemberConversion {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    static final String BASIS = "北京时间，含起止日，最多 31 天。首次付费和续费按会员款确认日统计。转化按区间内首次充电实付日归组，"
            + "排除此前已在本运营商购买的车主，计截至结束日首次购买者。成长等级变动不是付费转化。";
    private static final String MEMBER_HISTORY = " FROM member_purchase prior WHERE prior.tenant_id=";
    private final JdbcTemplate db;
    private final OperatorService operators;

    OperatorMemberConversion(JdbcTemplate db, OperatorService operators) {
        this.db = db;
        this.operators = operators;
    }

    public static class MemberConversionFigures {
        @Schema(description = "在本运营商首次确认会员付费的车主数，按会员款确认日统计")
        public long firstPaidMembers;
        @Schema(description = "本运营商非首笔的已确认会员购买单数，含到期后再次购买")
        public long renewalOrders;
        @Schema(description = "区间内有充电实付且在该区间首笔充电付款前未付费开通本运营商会员的去重车主数")
        public long eligibleChargingOwners;
        @Schema(description = "本行符合条件的车主中，于期末前首次确认会员付费的人数，仍按区间首笔充电付款日归组")
        public long convertedChargingOwners;

        @Schema(description = "转化人数除以符合条件的车主数，返回两位小数的百分数（不带 %）；无分母为 null", nullable = true)
        public String getConversionPercent() {
            return eligibleChargingOwners == 0 ? null : BigDecimal.valueOf(convertedChargingOwners).movePointRight(2)
                    .divide(BigDecimal.valueOf(eligibleChargingOwners), 2, RoundingMode.HALF_UP).toPlainString();
        }

        void add(MemberConversionFigures day) {
            firstPaidMembers += day.firstPaidMembers;
            renewalOrders += day.renewalOrders;
            eligibleChargingOwners += day.eligibleChargingOwners;
            convertedChargingOwners += day.convertedChargingOwners;
        }
    }

    public static class MemberConversionDay extends MemberConversionFigures {
        public final LocalDate day;

        MemberConversionDay(LocalDate day) { this.day = day; }
    }

    public static class OperatorMemberConversionReport {
        public final String tenantId, operatorName;
        public final LocalDate from, to;
        public final MemberConversionFigures total = new MemberConversionFigures();
        public final List<MemberConversionDay> days = new ArrayList<>();

        OperatorMemberConversionReport(long tenant, String operator, LocalDate from, LocalDate to) {
            tenantId = Long.toString(tenant);
            operatorName = operator;
            this.from = from;
            this.to = to;
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new MemberConversionDay(day));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperatorMemberConversionReport report(long actor, long tenant, LocalDate from, LocalDate to) {
        return summarize(actor, tenant, from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long tenant, LocalDate from, LocalDate to) {
        byte[] data = OperatorMemberConversionWorkbook.write(summarize(actor, tenant, from, to));
        operators.audit(actor, tenant, null, "OPERATOR_MEMBER_CONVERSION_EXPORT", null, from + " ~ " + to);
        return data;
    }

    private OperatorMemberConversionReport summarize(long actor, long tenant, LocalDate from, LocalDate to) {
        String operator = operators.managedName(actor, tenant, false);
        StationOperations.validateRange(from, to);
        OperatorMemberConversionReport report = new OperatorMemberConversionReport(tenant, operator, from, to);
        collectPurchases(report, tenant);
        collectChargingCohort(report, tenant);
        report.days.forEach(report.total::add);
        return report;
    }

    private void collectPurchases(OperatorMemberConversionReport report, long tenant) {
        List<Object> params = new ArrayList<>();
        String bucket = activityBucket(report, "p.recorded_ms", params);
        params.add(tenant);
        params.add(midnight(report.from));
        params.add(midnight(report.to.plusDays(1)));
        db.query("SELECT " + bucket + " AS activity_day,COUNT(*),SUM(CASE WHEN p.id=(SELECT prior.id"
                        + MEMBER_HISTORY + "p.tenant_id AND prior.owner_id=p.owner_id AND prior.state='PAID'"
                        + " ORDER BY prior.recorded_ms,prior.id LIMIT 1) THEN 1 ELSE 0 END)"
                        + " FROM member_purchase p WHERE p.tenant_id=? AND p.state='PAID' AND p.recorded_ms>=?"
                        + " AND p.recorded_ms<? GROUP BY activity_day", row -> {
            MemberConversionDay day = report.days.get(row.getInt(1));
            day.firstPaidMembers = row.getLong(3);
            day.renewalOrders = row.getLong(2) - day.firstPaidMembers;
        }, params.toArray());
    }

    private void collectChargingCohort(OperatorMemberConversionReport report, long tenant) {
        List<Object> params = new ArrayList<>();
        String bucket = activityBucket(report, "cohort.charge_ms", params);
        long end = midnight(report.to.plusDays(1));
        params.add(end);
        params.add(tenant);
        params.add(midnight(report.from));
        params.add(end);
        db.query("SELECT " + bucket + " AS activity_day,COUNT(*),SUM(CASE WHEN cohort.member_ms<? THEN 1 ELSE 0 END)"
                        + " FROM (SELECT charging.charge_ms,(SELECT MIN(prior.recorded_ms)" + MEMBER_HISTORY
                        + "charging.tenant_id AND prior.owner_id=charging.owner_id AND prior.state='PAID') AS member_ms"
                        + " FROM (SELECT pay.tenant_id,o.owner_id,MIN(pay.recorded_ms) AS charge_ms"
                        + " FROM payment_record pay JOIN charge_order o ON o.tenant_id=pay.tenant_id AND o.order_no=pay.order_no"
                        + " WHERE pay.tenant_id=? AND pay.recorded_ms>=? AND pay.recorded_ms<?"
                        + " GROUP BY pay.tenant_id,o.owner_id) charging) cohort"
                        + " WHERE cohort.member_ms IS NULL OR cohort.member_ms>=cohort.charge_ms GROUP BY activity_day", row -> {
            MemberConversionDay day = report.days.get(row.getInt(1));
            day.eligibleChargingOwners = row.getLong(2);
            day.convertedChargingOwners = row.getLong(3);
        }, params.toArray());
    }

    private static String activityBucket(OperatorMemberConversionReport report, String timestamp, List<Object> params) {
        int last = report.days.size() - 1;
        if (last == 0) return "0";
        StringBuilder bucket = new StringBuilder("CASE");
        for (int index = 0; index < last; index++) {
            bucket.append(" WHEN ").append(timestamp).append("<? THEN ").append(index);
            params.add(midnight(report.days.get(index + 1).day));
        }
        return bucket.append(" ELSE ").append(last).append(" END").toString();
    }

    private static long midnight(LocalDate day) { return day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }
}
