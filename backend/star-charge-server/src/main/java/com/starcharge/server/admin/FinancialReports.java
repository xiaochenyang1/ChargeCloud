package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;

@Service
public class FinancialReports {
    static final String MONTH = "[1-9][0-9]{3}-[0-9]{2}";
    static final String DAY = MONTH + "-[0-9]{2}";
    private final DailyReconciliation reconciliation;
    private final OperatorService operators;

    FinancialReports(DailyReconciliation reconciliation, OperatorService operators) {
        this.reconciliation = reconciliation;
        this.operators = operators;
    }

    @Schema(nullable = true, description = "收退款笔数和金额。没有已导入账单时，渠道流水返回 null。")
    public static class CashFlow extends DailyReconciliation.Totals {
        public int payments, refunds;

        @Override
        void add(String kind, BigDecimal amount, boolean membership) {
            if (amount == null) return;
            super.add(kind, amount, membership);
            if ("PAYMENT".equals(kind)) payments++;
            else refunds++;
        }

        void add(CashFlow other) {
            paid = paid.add(other.paid);
            refunded = refunded.add(other.refunded);
            membershipPaid = membershipPaid.add(other.membershipPaid);
            membershipPayments += other.membershipPayments;
            payments += other.payments;
            refunds += other.refunds;
        }
    }

    @Schema(description = "local 为本地流水。channel 为已导入账单的成功流水，完全未导入时为空。差异笔数仅统计已导入日。")
    public static class FinancialFigures {
        public CashFlow local = new CashFlow();

        public CashFlow channel;

        public int differences, openDifferences;
    }

    public static class FinancialDay extends FinancialFigures {
        public LocalDate day;

        @Schema(description = "渠道日账单版本，0 表示未导入")
        public int revision;
    }

    public static class FinancialReport {
        public String period, tenantId, stationId, scopeName;
        public int coveredDays;
        public FinancialFigures total = new FinancialFigures();
        public List<FinancialDay> days = new ArrayList<>();

        void append(LocalDate date, DailyReconciliation.LedgerDay ledger) {
            FinancialDay day = new FinancialDay();
            day.day = date;
            day.revision = ledger.revision;
            if (day.revision > 0) day.channel = new CashFlow();
            for (DailyReconciliation.Entry e : ledger.rows.values()) {
                day.local.addLocal(e);
                if (day.channel != null) day.channel.addChannel(e);
                if ("DIFFERENCE".equals(e.result)) {
                    day.differences++;
                    if (e.reviewNote == null) day.openDifferences++;
                }
            }
            days.add(day);
            total.local.add(day.local);
            if (day.channel != null) {
                coveredDays++;
                if (total.channel == null) total.channel = new CashFlow();
                total.channel.add(day.channel);
            }
            total.differences += day.differences;
            total.openDifferences += day.openDifferences;
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FinancialReport report(long actor, long tenant, String period, Long station) {
        LocalDate first, last;
        try {
            if (period.matches(MONTH)) {
                YearMonth month = YearMonth.parse(period);
                first = month.atDay(1);
                last = month.atEndOfMonth();
            } else if (period.matches(DAY)) {
                first = last = LocalDate.parse(period);
            } else throw new DateTimeException("period");
        } catch (DateTimeException e) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PERIOD", "请输入有效的交易日或月份");
        }
        FinancialReport result = new FinancialReport();
        result.scopeName = reconciliation.reportScope(actor, tenant, station);
        result.tenantId = String.valueOf(tenant);
        result.stationId = station == null ? null : station.toString();
        result.period = period;
        // Bound the number of days of transaction evidence retained at once in a monthly snapshot.
        for (LocalDate day = first; !day.isAfter(last); day = day.plusWeeks(1)) {
            LocalDate end = day.plusDays(6);
            reconciliation
                    .ledgerDays(tenant, day, end.isAfter(last) ? last : end, station)
                    .forEach(result::append);
        }
        return result;
    }

    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public byte[] export(long actor, long tenant, String period, Long station) {
        FinancialReport report = report(actor, tenant, period, station);
        byte[] file = FinancialWorkbook.write(report);
        operators.audit(actor, tenant, station, "FINANCE_REPORT_EXPORT", null, period);
        return file;
    }
}
