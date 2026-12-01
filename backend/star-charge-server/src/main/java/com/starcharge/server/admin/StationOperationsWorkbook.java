package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialWorkbook.decimalCell;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.StationOperations.OperationsDay;
import com.starcharge.server.admin.StationOperations.OperationsFigures;
import com.starcharge.server.admin.StationOperations.StationOperationsReport;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class StationOperationsWorkbook {
    private static final String MONEY = "#,##0.00";
    private static final List<String> COLUMNS = Arrays.asList("日期（北京时间）", "创建订单数", "已出账会话数",
            "已出账电量（kWh）", "本地实收（元）", "成功退款（元）", "净收款（元）", "新发告警数", "其中故障告警数");

    private StationOperationsWorkbook() {}

    static byte[] write(StationOperationsReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("站点", report.stationName, "站点编号", report.stationId));
            summary.add(Arrays.asList("统计区间（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("口径", "订单按创建日，电量按已出账会话结束日，收退款按本地入账日，告警按发生日"));
            summary.add(new ArrayList<>(COLUMNS));
            summary.add(row("区间合计", report.total));
            writer.write(summary, EasyExcel.writerSheet(0, "运营汇总").build());
            List<List<Object>> rows = new ArrayList<>();
            for (OperationsDay day : report.days) rows.add(row(day.day.toString(), day));
            writer.write(rows, EasyExcel.writerSheet(1, "每日明细")
                    .head(COLUMNS.stream().map(Collections::singletonList).collect(Collectors.toList())).build());
        }
        return out.toByteArray();
    }

    private static List<Object> row(String label, OperationsFigures figures) {
        return Arrays.asList(label, figures.createdOrders, figures.billedOrders, decimalCell(figures.energy, "#,##0.000"),
                decimalCell(figures.paid, MONEY), decimalCell(figures.refunded, MONEY), decimalCell(figures.paid.subtract(figures.refunded), MONEY),
                figures.alarms, figures.faultAlarms);
    }
}
