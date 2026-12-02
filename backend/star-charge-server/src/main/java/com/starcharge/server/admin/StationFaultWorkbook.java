package com.starcharge.server.admin;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.DeviceAlarms.Kind;
import com.starcharge.server.admin.StationFaultStatistics.FaultFigures;
import com.starcharge.server.admin.StationFaultStatistics.FaultKindFigures;
import com.starcharge.server.admin.StationFaultStatistics.FaultStatisticsDay;
import com.starcharge.server.admin.StationFaultStatistics.StationFaultReport;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class StationFaultWorkbook {
    private StationFaultWorkbook() {}

    static byte[] write(StationFaultReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("站点", report.stationName, "站点编号", report.stationId));
            summary.add(Arrays.asList("日期范围（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("口径", StationFaultStatistics.BASIS));
            summary.add(new ArrayList<>(columns("范围")));
            summary.add(row("合计", report.total));
            writer.write(summary, EasyExcel.writerSheet(0, "故障汇总").build());

            List<List<Object>> kinds = new ArrayList<>();
            for (FaultKindFigures figures : report.kinds) kinds.add(row(label(figures.kind), figures));
            writer.write(kinds, EasyExcel.writerSheet(1, "按类型汇总").head(head("告警类型")).build());

            List<List<Object>> days = new ArrayList<>();
            for (FaultStatisticsDay figures : report.days) days.add(row(figures.day.toString(), figures));
            writer.write(days, EasyExcel.writerSheet(2, "每日明细").head(head("日期")).build());
        }
        return out.toByteArray();
    }

    private static List<String> columns(String title) {
        return Arrays.asList(title, "告警发生", "设备或枪恢复", "启停超时核实", "工单验收通过");
    }

    private static List<List<String>> head(String title) {
        return columns(title).stream().map(Collections::singletonList).collect(Collectors.toList());
    }

    private static List<Object> row(String title, FaultFigures figures) {
        return Arrays.asList(title, figures.openedAlarms, figures.recoveredAlarms, figures.verifiedTimeouts, figures.acceptedTickets);
    }

    private static String label(Kind kind) {
        switch (kind) {
            case OFFLINE: return "设备离线";
            case GUN_FAULT: return "充电枪故障";
            case START_TIMEOUT: return "启动超时";
            case STOP_TIMEOUT: return "停充超时";
            case START_REJECTED: return "设备拒绝启动";
            case CHARGE_FAULT: return "充电故障停充";
            default: return kind.name();
        }
    }
}
