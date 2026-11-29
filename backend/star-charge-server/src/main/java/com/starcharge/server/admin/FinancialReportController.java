package com.starcharge.server.admin;

import com.starcharge.server.admin.FinancialReports.FinancialReport;
import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.payment.MembershipPurchases;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.validation.constraints.Pattern;

@Validated
@RestController
@Tag(name = "财务报表")
@SecurityRequirement(name = "adminBearer")
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "401",
        description = "需要有效的后台令牌",
        content =
                @Content(
                        mediaType = "application/json",
                        schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "404",
        description = "运营商或站点不存在或未获授权",
        content =
                @Content(
                        mediaType = "application/json",
                        schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "400",
        description = "日期、月份或站点参数无效",
        content =
                @Content(
                        mediaType = "application/json",
                        schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@RequestMapping("/api/v1/admin/operators/{tenantId}/financial-reports")
public class FinancialReportController {
    public static final String XLSX =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private final FinancialReports reports;

    private final MembershipPurchases purchases;

    FinancialReportController(FinancialReports reports, MembershipPurchases purchases) {
        this.purchases = purchases;
        this.reports = reports;
    }

    @GetMapping(
            value = "/membership-purchases/{purchaseNo}",
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "核查运营商会员购买单",
            description = "运营商管理员按购买单号查看下单时的套餐、金额、支付及权益期限。站长和其他运营商返回 404。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "会员购买单快照",
            useReturnTypeSchema = true)
    public ApiResponse<MembershipPurchases.MemberPurchase> financialMembershipPurchase(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable String purchaseNo) {
        return ApiResponse.success(
                purchases.operatorDetail((Long) actor.getPrincipal(), tenantId, purchaseNo));
    }

    @GetMapping(value = "/daily/{day}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "查询财务日报",
            description = "按北京时间交易日统计充电收退款和运营商会员实付，会员笔数与金额含在总收款内。站长须指定获授权的站点 ID。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "财务报表",
            useReturnTypeSchema = true)
    public ApiResponse<FinancialReport> dailyFinancialReport(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable @Pattern(regexp = FinancialReports.DAY) String day,
            @RequestParam(required = false) Long stationId) {
        return ApiResponse.success(
                reports.report((Long) actor.getPrincipal(), tenantId, day, stationId));
    }

    @GetMapping(value = "/monthly/{month}", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(
            summary = "查询财务月报",
            description =
                    "按北京时间自然月逐日汇总充电流水与会员实付，站点仅汇总本站充电流水。本地流水覆盖整月，渠道仅合计已导入日，coveredDays"
                        + " 为已导入天数。站长须指定获授权的站点 ID。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "财务报表",
            useReturnTypeSchema = true)
    public ApiResponse<FinancialReport> monthlyFinancialReport(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable @Pattern(regexp = FinancialReports.MONTH) String month,
            @RequestParam(required = false) Long stationId) {
        return ApiResponse.success(
                reports.report((Long) actor.getPrincipal(), tenantId, month, stationId));
    }

    @GetMapping("/export/{period}")
    @Operation(
            summary = "导出财务报表 Excel",
            description =
                    "period 填 YYYY-MM-DD 或"
                        + " YYYY-MM。沿用对应查询的运营商与站点权限，生成汇总和每日明细两张工作表，运营商文件单列其中会员收款，并记录导出操作。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "Excel 财务报表",
            content =
                    @Content(
                            mediaType = XLSX,
                            schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportFinancialReport(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable String period,
            @RequestParam(required = false) Long stationId) {
        byte[] file = reports.export((Long) actor.getPrincipal(), tenantId, period, stationId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XLSX))
                .cacheControl(CacheControl.noStore())
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=\"finance-" + tenantId + "-" + period + ".xlsx\"")
                .body(file);
    }
}
