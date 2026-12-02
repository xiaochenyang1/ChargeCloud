package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialWorkbook.decimalCell;

import com.alibaba.excel.EasyExcel;
import com.starcharge.server.admin.AdminChargingOrders.AdminChargingOrder;
import com.starcharge.server.admin.AdminChargingOrders.OrderState;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

final class AdminChargingOrderWorkbook {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS")
            .withZone(AdminChargingOrders.BEIJING);
    private static final List<String> COLUMNS = Arrays.asList("订单号", "站点编号", "下单时站点", "车主编号", "设备编号", "枪号",
            "订单状态", "支付状态", "创建时间（北京时间）", "启动时间（北京时间）", "结束时间（北京时间）",
            "账单号", "已出账电量（kWh）", "应付（元）", "实收（元，未扣退款）");

    private AdminChargingOrderWorkbook() {}

    static byte[] write(List<AdminChargingOrder> orders) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        EasyExcel.write(out).head(COLUMNS.stream().map(Collections::singletonList).collect(Collectors.toList()))
                .sheet("充电订单").doWrite(orders.stream().map(AdminChargingOrderWorkbook::row).collect(Collectors.toList()));
        return out.toByteArray();
    }

    private static List<Object> row(AdminChargingOrder order) {
        return Arrays.asList(order.orderNo, order.stationId, order.stationName, order.ownerId, order.deviceCode, order.gunNo,
                OrderState.labelFor(order.state), order.paymentState.label, time(order.createdAt), time(order.startedAt),
                time(order.endedAt), order.billNo, number(order.energyKwh, "#,##0.000"), number(order.payable, "#,##0.00"),
                number(order.paidAmount, "#,##0.00"));
    }

    private static String time(Long epoch) { return epoch == null ? null : TIME.format(Instant.ofEpochMilli(epoch)); }

    private static Object number(String value, String pattern) {
        return value == null ? null : decimalCell(new BigDecimal(value), pattern);
    }
}
