package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialWorkbook.decimalCell;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.StationTariffAnalysis.StationTariffReport;
import com.starcharge.server.admin.StationTariffAnalysis.TariffAnalysisDay;
import com.starcharge.server.admin.StationTariffAnalysis.TariffBandFigures;
import com.starcharge.server.admin.StationTariffAnalysis.TariffFigures;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class StationTariffWorkbook {
    private static final String AMOUNT = "#,##0.0000000";
    private static final List<String> COLUMNS = Arrays.asList("时段", "分段数", "电量（kWh）", "电费（元）", "服务费（元）", "分段原金额合计（元）");

    private StationTariffWorkbook() {}

    static byte[] write(StationTariffReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("站点", report.stationName, "站点编号", report.stationId));
            summary.add(Arrays.asList("会话结束日（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("口径", "按会话结束日归集历史账单分段；金额未按单舍入，不含优惠、停车费、支付或退款"));
            summary.add(new ArrayList<>(COLUMNS));
            summary.add(row(report.total, "合计"));
            for (TariffBandFigures band : report.bands) summary.add(row(band, band.band.label));
            writer.write(summary, EasyExcel.writerSheet(0, "时段汇总").build());

            List<String> columns = new ArrayList<>(Collections.singletonList("会话结束日"));
            columns.addAll(COLUMNS);
            List<List<Object>> detail = new ArrayList<>();
            for (TariffAnalysisDay day : report.days) {
                for (TariffBandFigures band : day.bands) detail.add(row(band, day.day.toString(), band.band.label));
            }
            writer.write(detail, EasyExcel.writerSheet(1, "每日时段明细")
                    .head(columns.stream().map(Collections::singletonList).collect(Collectors.toList())).build());
        }
        return out.toByteArray();
    }

    private static List<Object> row(TariffFigures figures, Object... prefix) {
        List<Object> result = new ArrayList<>(Arrays.asList(prefix));
        result.add(figures.segmentCount);
        result.add(decimalCell(figures.energy, "#,##0.000"));
        result.add(decimalCell(figures.electricity, AMOUNT));
        result.add(decimalCell(figures.service, AMOUNT));
        result.add(decimalCell(figures.electricity.add(figures.service), AMOUNT));
        return result;
    }
}
