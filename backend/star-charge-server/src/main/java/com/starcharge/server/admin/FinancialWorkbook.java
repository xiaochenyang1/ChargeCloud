package com.starcharge.server.admin;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.alibaba.excel.metadata.data.DataFormatData;
import com.alibaba.excel.metadata.data.WriteCellData;
import com.alibaba.excel.write.style.column.LongestMatchColumnWidthStyleStrategy;
import com.starcharge.server.admin.FinancialReports.*;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Collectors;

final class FinancialWorkbook {
    private FinancialWorkbook() {}

    static byte[] write(FinancialReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer =
                EasyExcel.write(out)
                        .inMemory(true)
                        .registerWriteHandler(new LongestMatchColumnWidthStyleStrategy())
                        .build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("报表期间（北京时间）", report.period));
            summary.add(Arrays.asList("统计范围", report.scopeName));
            summary.add(Arrays.asList("运营商 ID", report.tenantId));
            if (report.stationId != null) summary.add(Arrays.asList("站点 ID", report.stationId));
            summary.add(
                    Arrays.asList(
                            "渠道账单覆盖", report.coveredDays + " / " + report.days.size() + " 天"));
            summary.add(
                    Arrays.asList(
                            "已导入日差异笔数", report.coveredDays == 0 ? null : report.total.differences));
            summary.add(
                    Arrays.asList(
                            "其中待处理笔数",
                            report.coveredDays == 0 ? null : report.total.openDifferences));
            boolean operator = report.stationId == null;
            List<Object> flowHeader =
                    new ArrayList<>(
                            Arrays.asList("来源", "收款笔数", "收款（元）", "退款笔数", "退款（元）", "净收款（元）"));
            if (operator) flowHeader.addAll(Arrays.asList("其中会员笔数", "其中会员收款（元）"));
            summary.add(flowHeader);
            summary.add(flow("本地流水", report.total.local, operator));
            summary.add(flow("渠道成功流水（已导入日）", report.total.channel, operator));
            writer.write(summary, EasyExcel.writerSheet(0, "报表汇总").build());

            List<List<Object>> detail = new ArrayList<>();
            for (FinancialDay day : report.days) {
                List<Object> row =
                        new ArrayList<>(
                                Arrays.asList(
                                        day.day.toString(),
                                        day.revision == 0 ? "待导入" : "第 " + day.revision + " 版"));
                row.addAll(values(day.local));
                row.addAll(values(day.channel));
                row.add(day.channel == null ? null : day.differences);
                row.add(day.channel == null ? null : day.openDifferences);
                if (operator) {
                    addMembership(row, day.local);
                    addMembership(row, day.channel);
                }
                detail.add(row);
            }
            List<List<String>> columns =
                    Arrays.asList(
                                    "交易日（北京时间）",
                                    "渠道账单",
                                    "本地收款笔数",
                                    "本地收款（元）",
                                    "本地退款笔数",
                                    "本地退款（元）",
                                    "本地净收款（元）",
                                    "渠道收款笔数",
                                    "渠道收款（元）",
                                    "渠道退款笔数",
                                    "渠道退款（元）",
                                    "渠道净收款（元）",
                                    "差异笔数",
                                    "待处理笔数")
                            .stream()
                            .map(Collections::singletonList)
                            .collect(Collectors.toList());
            if (operator) {
                for (String label :
                        Arrays.asList("本地其中会员笔数", "本地其中会员收款（元）", "渠道其中会员笔数", "渠道其中会员收款（元）"))
                    columns.add(Collections.singletonList(label));
            }
            writer.write(detail, EasyExcel.writerSheet(1, "每日明细").head(columns).build());
        }
        return out.toByteArray();
    }

    private static List<Object> flow(String source, CashFlow cash, boolean operator) {
        List<Object> row = new ArrayList<>();
        row.add(source);
        row.addAll(values(cash));
        if (operator) addMembership(row, cash);
        return row;
    }

    private static void addMembership(List<Object> row, CashFlow cash) {
        row.add(cash == null ? null : cash.membershipPayments);
        row.add(cash == null ? null : money(cash.membershipPaid));
    }

    private static List<Object> values(CashFlow cash) {
        if (cash == null) return Collections.nCopies(5, null);
        return Arrays.asList(
                cash.payments,
                money(cash.paid),
                cash.refunds,
                money(cash.refunded),
                money(cash.getNet()));
    }

    private static Object money(BigDecimal value) {
        return decimalCell(value, "#,##0.00");
    }

    static Object decimalCell(BigDecimal value, String pattern) {
        // Excel numeric cells only retain 15 significant digits.
        if (value.precision() > 15) return value.toPlainString();
        WriteCellData<BigDecimal> cell = new WriteCellData<>(value);
        DataFormatData format = new DataFormatData();
        format.setFormat(pattern);
        cell.getOrCreateStyle().setDataFormatData(format);
        return cell;
    }
}
