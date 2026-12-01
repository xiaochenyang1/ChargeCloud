package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorCustomerGrowth {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    static final String BASIS = "北京时间，含起止日，最多 31 天。仅统计本运营商已入账的充电实付或会员套餐实付。"
            + "每位车主按区间内首笔实付日归组；区间前无本运营商实付为首消费，有则为回访。"
            + "期内注册且首消费为首消费的子集，不是平台总注册量。";
    private final JdbcTemplate db;
    private final OperatorService operators;

    OperatorCustomerGrowth(JdbcTemplate db, OperatorService operators) {
        this.db = db;
        this.operators = operators;
    }

    public static class CustomerGrowthFigures {
        @Schema(description = "本行在所选区间内有实付的去重车主数，按区间内首笔实付日归组")
        public long payingOwners;
        @Schema(description = "所选区间前未在本运营商实付、在区间内首次实付的车主数")
        public long firstTimeOwners;
        @Schema(description = "所选区间前已有本运营商实付、本区间再次实付的车主数")
        public long returningOwners;
        @Schema(description = "本行首消费车主中，账号在所选区间内注册的人数；仍按实付日归组")
        public long newlyRegisteredFirstTimeOwners;

        void add(CustomerGrowthFigures day) {
            payingOwners += day.payingOwners;
            firstTimeOwners += day.firstTimeOwners;
            returningOwners += day.returningOwners;
            newlyRegisteredFirstTimeOwners += day.newlyRegisteredFirstTimeOwners;
        }
    }

    public static class CustomerGrowthDay extends CustomerGrowthFigures {
        public final LocalDate day;

        CustomerGrowthDay(LocalDate day) { this.day = day; }
    }

    public static class OperatorCustomerGrowthReport {
        public final String tenantId, operatorName;
        public final LocalDate from, to;
        public final CustomerGrowthFigures total = new CustomerGrowthFigures();
        public final List<CustomerGrowthDay> days = new ArrayList<>();

        OperatorCustomerGrowthReport(long tenant, String operator, LocalDate from, LocalDate to) {
            tenantId = Long.toString(tenant);
            operatorName = operator;
            this.from = from;
            this.to = to;
            for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) days.add(new CustomerGrowthDay(day));
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperatorCustomerGrowthReport report(long actor, long tenant, LocalDate from, LocalDate to) {
        return summarize(actor, tenant, from, to);
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long tenant, LocalDate from, LocalDate to) {
        byte[] data = OperatorCustomerGrowthWorkbook.write(summarize(actor, tenant, from, to));
        operators.audit(actor, tenant, null, "OPERATOR_CUSTOMER_GROWTH_EXPORT", null, from + " ~ " + to);
        return data;
    }

    private OperatorCustomerGrowthReport summarize(long actor, long tenant, LocalDate from, LocalDate to) {
        String operator = operators.managedName(actor, tenant, false);
        StationOperations.validateRange(from, to);
        OperatorCustomerGrowthReport report = new OperatorCustomerGrowthReport(tenant, operator, from, to);
        List<Object> params = new ArrayList<>();
        int last = report.days.size() - 1;
        StringBuilder bucket = new StringBuilder(last == 0 ? "0" : "CASE");
        for (int index = 0; index < last; index++) {
            bucket.append(" WHEN cohort.first_paid_ms<? THEN ").append(index);
            params.add(midnight(report.days.get(index + 1).day));
        }
        if (last > 0) bucket.append(" ELSE ").append(last).append(" END");
        LocalDate endDay = to.plusDays(1);
        long start = midnight(from), end = midnight(endDay);
        params.addAll(Arrays.asList(from.atStartOfDay(), endDay.atStartOfDay(), tenant, start, tenant, start,
                tenant, start, end, tenant, start, end));
        db.query("SELECT " + bucket + " AS activity_day,COUNT(*),SUM(cohort.is_first),"
                        + " SUM(CASE WHEN cohort.is_first=1 AND cohort.created_at>=? AND cohort.created_at<? THEN 1 ELSE 0 END)"
                        + " FROM (SELECT buyers.first_paid_ms,a.created_at,CASE WHEN EXISTS (SELECT 1 FROM charge_order prior_order"
                        + " JOIN payment_record prior_pay ON prior_pay.tenant_id=prior_order.tenant_id AND prior_pay.order_no=prior_order.order_no"
                        + " WHERE prior_order.owner_id=buyers.owner_id AND prior_order.tenant_id=? AND prior_pay.recorded_ms<?)"
                        + " OR EXISTS (SELECT 1 FROM member_purchase prior_member WHERE prior_member.owner_id=buyers.owner_id"
                        + " AND prior_member.tenant_id=? AND prior_member.state='PAID' AND prior_member.recorded_ms<?)"
                        + " THEN 0 ELSE 1 END AS is_first"
                        + " FROM (SELECT activity.owner_id,MIN(activity.paid_ms) AS first_paid_ms"
                        + " FROM (SELECT o.owner_id,pay.recorded_ms AS paid_ms FROM payment_record pay JOIN charge_order o"
                        + " ON o.tenant_id=pay.tenant_id AND o.order_no=pay.order_no"
                        + " WHERE pay.tenant_id=? AND pay.recorded_ms>=? AND pay.recorded_ms<?"
                        + " UNION ALL SELECT m.owner_id,m.recorded_ms AS paid_ms FROM member_purchase m"
                        + " WHERE m.tenant_id=? AND m.state='PAID' AND m.recorded_ms>=? AND m.recorded_ms<?) activity"
                        + " GROUP BY activity.owner_id) buyers JOIN charge_owner a ON a.id=buyers.owner_id) cohort GROUP BY activity_day", row -> {
            CustomerGrowthDay day = report.days.get(row.getInt(1));
            day.payingOwners = row.getLong(2);
            day.firstTimeOwners = row.getLong(3);
            day.returningOwners = day.payingOwners - day.firstTimeOwners;
            day.newlyRegisteredFirstTimeOwners = row.getLong(4);
        }, params.toArray());
        report.days.forEach(report.total::add);
        return report;
    }

    private static long midnight(LocalDate day) { return day.atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }
}
