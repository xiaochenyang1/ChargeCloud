package com.starcharge.server.admin;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.OperatorCustomerGrowth.CustomerGrowthDay;
import com.starcharge.server.admin.OperatorCustomerGrowth.CustomerGrowthFigures;
import com.starcharge.server.admin.OperatorCustomerGrowth.OperatorCustomerGrowthReport;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class OperatorCustomerGrowthWorkbook {
    private static final List<String> COLUMNS = Arrays.asList("日期", "实付车主", "首消费车主", "回访实付车主", "期内注册且首消费");

    private OperatorCustomerGrowthWorkbook() {}

    static byte[] write(OperatorCustomerGrowthReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("运营商", report.operatorName, "运营商编号", report.tenantId));
            summary.add(Arrays.asList("日期范围（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("口径", OperatorCustomerGrowth.BASIS));
            summary.add(new ArrayList<>(COLUMNS));
            summary.add(row("合计", report.total));
            writer.write(summary, EasyExcel.writerSheet(0, "增长汇总").build());

            List<List<Object>> detail = new ArrayList<>();
            for (CustomerGrowthDay day : report.days) detail.add(row(day.day.toString(), day));
            writer.write(detail, EasyExcel.writerSheet(1, "每日明细")
                    .head(COLUMNS.stream().map(Collections::singletonList).collect(Collectors.toList())).build());
        }
        return out.toByteArray();
    }

    private static List<Object> row(String label, CustomerGrowthFigures figures) {
        return Arrays.asList(label, figures.payingOwners, figures.firstTimeOwners, figures.returningOwners, figures.newlyRegisteredFirstTimeOwners);
    }
}
