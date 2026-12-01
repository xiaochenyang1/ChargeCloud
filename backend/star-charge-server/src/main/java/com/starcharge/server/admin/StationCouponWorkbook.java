package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialWorkbook.decimalCell;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.StationCouponAnalysis.CouponAnalysisDay;
import com.starcharge.server.admin.StationCouponAnalysis.CouponFigures;
import com.starcharge.server.admin.StationCouponAnalysis.CouponSourceFigures;
import com.starcharge.server.admin.StationCouponAnalysis.StationCouponReport;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class StationCouponWorkbook {
    private static final List<String> COLUMNS = Arrays.asList("到账券数", "核销券数", "账单优惠（元）", "本批截至期末已核销", "本批核销率");

    private StationCouponWorkbook() {}

    static byte[] write(StationCouponReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("站点", report.stationName, "站点编号", report.stationId));
            summary.add(Arrays.asList("日期范围（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("口径", StationCouponAnalysis.BASIS));
            summary.add(new ArrayList<>(columns("来源")));
            summary.add(row("合计", report.total));
            for (CouponSourceFigures source : report.sources) summary.add(row(source.source.label, source));
            writer.write(summary, EasyExcel.writerSheet(0, "渠道汇总").build());

            List<List<Object>> detail = new ArrayList<>();
            for (CouponAnalysisDay day : report.days) detail.add(row(day.day.toString(), day));
            writer.write(detail, EasyExcel.writerSheet(1, "每日明细")
                    .head(columns("日期").stream().map(Collections::singletonList).collect(Collectors.toList())).build());
        }
        return out.toByteArray();
    }

    private static List<String> columns(String label) {
        List<String> result = new ArrayList<>();
        result.add(label);
        result.addAll(COLUMNS);
        return result;
    }

    private static List<Object> row(String label, CouponFigures figures) {
        String percent = figures.getIssuedRedemptionPercent();
        return Arrays.asList(label, figures.issuedCount, figures.redeemedCount, decimalCell(figures.discount, "#,##0.00"),
                figures.issuedRedeemedCount, percent == null ? null : decimalCell(new BigDecimal(percent).movePointLeft(2), "0.00%"));
    }
}
