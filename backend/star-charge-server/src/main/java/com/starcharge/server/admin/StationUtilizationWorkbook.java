package com.starcharge.server.admin;

import com.alibaba.excel.EasyExcel;
import com.alibaba.excel.ExcelWriter;
import com.starcharge.server.admin.StationUtilization.DeviceUtilization;
import com.starcharge.server.admin.StationUtilization.StationUtilizationReport;
import com.starcharge.server.admin.StationUtilization.UtilizationDay;
import com.starcharge.server.admin.StationUtilization.UtilizationFigures;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class StationUtilizationWorkbook {
    private static final List<String> METRICS = Arrays.asList("登记时长（毫秒）", "占用时长（毫秒）", "利用率");

    private StationUtilizationWorkbook() {}

    static byte[] write(StationUtilizationReport report) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ExcelWriter writer = EasyExcel.write(out).build()) {
            List<List<Object>> summary = new ArrayList<>();
            summary.add(Arrays.asList("站点", report.stationName, "站点编号", report.stationId));
            summary.add(Arrays.asList("日期范围（北京时间）", report.from + " ~ " + report.to));
            summary.add(Arrays.asList("快照时间", Instant.ofEpochMilli(report.asOfMs).atZone(StationUtilization.SHANGHAI).toOffsetDateTime().toString()));
            summary.add(Arrays.asList("口径", "占用时长 / 各枪位已登记时长；包含离线枪位，当日截至快照时间"));
            summary.add(new ArrayList<>(METRICS));
            summary.add(row(report.total));
            writer.write(summary, EasyExcel.writerSheet(0, "站点汇总").build());

            List<List<Object>> days = new ArrayList<>();
            for (UtilizationDay day : report.days) days.add(row(day, day.day.toString()));
            writer.write(days, EasyExcel.writerSheet(1, "每日利用率").head(headers("日期（北京时间）")).build());

            List<List<Object>> devices = new ArrayList<>();
            for (DeviceUtilization device : report.devices)
                devices.add(row(device, device.deviceId, device.deviceCode, device.deviceName, device.gunCount));
            writer.write(devices, EasyExcel.writerSheet(2, "设备明细").head(headers("设备编号", "设备编码", "设备名称", "登记枪位数")).build());
        }
        return out.toByteArray();
    }

    private static List<List<String>> headers(String... labels) {
        List<String> columns = new ArrayList<>(Arrays.asList(labels));
        columns.addAll(METRICS);
        return columns.stream().map(Collections::singletonList).collect(Collectors.toList());
    }

    private static List<Object> row(UtilizationFigures figures, Object... labels) {
        List<Object> cells = new ArrayList<>(Arrays.asList(labels));
        cells.add(FinancialWorkbook.decimalCell(BigDecimal.valueOf(figures.capacityMs), "0"));
        cells.add(FinancialWorkbook.decimalCell(BigDecimal.valueOf(figures.occupiedMs), "0"));
        String percent = figures.getUtilizationPercent();
        cells.add(percent == null ? null : FinancialWorkbook.decimalCell(new BigDecimal(percent).movePointLeft(2), "0.00%"));
        return cells;
    }
}
