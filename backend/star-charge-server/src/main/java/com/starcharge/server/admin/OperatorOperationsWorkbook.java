package com.starcharge.server.admin;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.OperatorOperations.OperatorOperationsReport;
import com.starcharge.server.admin.OperatorOperations.RankedStation;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class OperatorOperationsWorkbook {
    private OperatorOperationsWorkbook() {}

    static byte[] write(OperatorOperationsReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("运营商", report.operatorName, "运营商编号", report.tenantId));
            summary.add(Arrays.asList("统计区间（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("全部站点数", report.stationCount, "排行站点数", report.ranking.size(), "排行指标", report.metric.label));
            summary.add(Arrays.asList("口径", StationOperationsWorkbook.BASIS));
            summary.add(new ArrayList<>(StationOperationsWorkbook.METRIC_COLUMNS));
            summary.add(StationOperationsWorkbook.values(report.total));
            writer.write(summary, EasyExcel.writerSheet(0, "运营汇总").build());

            List<String> columns = new ArrayList<>(Arrays.asList("排名", "站点编号", "站点"));
            columns.addAll(StationOperationsWorkbook.METRIC_COLUMNS);
            List<List<Object>> ranking = new ArrayList<>();
            for (RankedStation station : report.ranking) {
                List<Object> row = new ArrayList<>(Arrays.asList(station.rank, station.stationId, station.stationName));
                row.addAll(StationOperationsWorkbook.values(station));
                ranking.add(row);
            }
            writer.write(ranking, EasyExcel.writerSheet(1, "站点排行")
                    .head(columns.stream().map(Collections::singletonList).collect(Collectors.toList())).build());
        }
        return out.toByteArray();
    }
}
