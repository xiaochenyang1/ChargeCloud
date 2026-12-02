package com.starcharge.server.admin;

import static com.starcharge.server.admin.AdminChargingOrders.ORDER_NUMBER;
import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.AdminChargingOrders.AdminChargingOrder;
import com.starcharge.server.admin.AdminChargingOrders.AdminChargingOrderPage;
import com.starcharge.server.admin.AdminChargingOrders.Filter;
import com.starcharge.server.admin.AdminChargingOrders.OrderState;
import com.starcharge.server.admin.AdminChargingOrders.PaymentState;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.Pattern;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/admin/orders")
@Tag(name = "后台充电订单")
@SecurityRequirement(name = "adminBearer")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "筛选、日期、分页参数不合法或导出结果超过上限",
        content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌",
        content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "指定站点或订单不存在或未获授权",
        content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class AdminChargingOrderController {
    private final AdminChargingOrders orders;

    AdminChargingOrderController(AdminChargingOrders orders) { this.orders = orders; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询获授权站点的充电订单", description = "按北京时间的订单创建日期筛选（含起止日，最多 31 天）。"
            + "不指定站点时只查当前账号获授权的站点。订单号、车主编号为精确匹配；按订单编号倒序分页。"
            + "支付状态以账单、当前支付单和本地入账为准，实收未扣退款。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "充电订单和翻页游标", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<AdminChargingOrderPage>> listAdminChargingOrders(@Parameter(hidden = true) Authentication actor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Min(1) Long stationId, @RequestParam(required = false) @Min(1) Long ownerId,
            @RequestParam(required = false) @Pattern(regexp = ORDER_NUMBER) String orderNo,
            @RequestParam(required = false) OrderState state, @RequestParam(required = false) PaymentState paymentState,
            @RequestParam(required = false) @Min(1) Long beforeId, @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size) {
        Filter filter = new Filter(from, to, stationId, ownerId, orderNo, state, paymentState);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(orders.list((Long) actor.getPrincipal(), filter, beforeId, size)));
    }

    @GetMapping(value = "/{orderNo}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "读取获授权的充电订单详情", description = "只返回订单快照、充电时间和出账与入账的摘要，不返回手机号、扫码令牌和渠道流水号。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "充电订单详情", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<AdminChargingOrder>> getAdminChargingOrder(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Pattern(regexp = ORDER_NUMBER) String orderNo) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(orders.detail((Long) actor.getPrincipal(), orderNo)));
    }

    @GetMapping(value = "/export", produces = XLSX)
    @Operation(summary = "导出获授权站点的充电订单 Excel", description = "与列表使用相同授权和筛选，不受翻页影响。最多导出 2000 条，超出时返回错误，不截断。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "充电订单工作簿",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportAdminChargingOrders(@Parameter(hidden = true) Authentication actor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Min(1) Long stationId, @RequestParam(required = false) @Min(1) Long ownerId,
            @RequestParam(required = false) @Pattern(regexp = ORDER_NUMBER) String orderNo,
            @RequestParam(required = false) OrderState state, @RequestParam(required = false) PaymentState paymentState) {
        byte[] body = orders.export((Long) actor.getPrincipal(), new Filter(from, to, stationId, ownerId, orderNo, state, paymentState));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("charging-orders-" + from + "-" + to + ".xlsx").build().toString())
                .body(body);
    }
}
