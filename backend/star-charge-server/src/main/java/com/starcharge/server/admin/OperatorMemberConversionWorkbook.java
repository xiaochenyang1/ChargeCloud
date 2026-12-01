package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialWorkbook.decimalCell;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.OperatorMemberConversion.MemberConversionDay;
import com.starcharge.server.admin.OperatorMemberConversion.MemberConversionFigures;
import com.starcharge.server.admin.OperatorMemberConversion.OperatorMemberConversionReport;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class OperatorMemberConversionWorkbook {
    private static final List<String> COLUMNS = Arrays.asList("日期", "首次付费人数", "续费单数", "可转化充电车主", "截至期末已转化", "转化率");

    private OperatorMemberConversionWorkbook() {}

    static byte[] write(OperatorMemberConversionReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("运营商", report.operatorName, "运营商编号", report.tenantId));
            summary.add(Arrays.asList("日期范围（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("口径", OperatorMemberConversion.BASIS));
            summary.add(new ArrayList<>(COLUMNS));
            summary.add(row("合计", report.total));
            writer.write(summary, EasyExcel.writerSheet(0, "转化汇总").build());

            List<List<Object>> detail = new ArrayList<>();
            for (MemberConversionDay day : report.days) detail.add(row(day.day.toString(), day));
            writer.write(detail, EasyExcel.writerSheet(1, "每日明细")
                    .head(COLUMNS.stream().map(Collections::singletonList).collect(Collectors.toList())).build());
        }
        return out.toByteArray();
    }

    private static List<Object> row(String label, MemberConversionFigures figures) {
        String percent = figures.getConversionPercent();
        return Arrays.asList(label, figures.firstPaidMembers, figures.renewalOrders, figures.eligibleChargingOwners,
                figures.convertedChargingOwners, percent == null ? null : decimalCell(new BigDecimal(percent).movePointLeft(2), "0.00%"));
    }
}
