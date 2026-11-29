package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.time.LocalDate;
import java.util.List;

import javax.validation.Valid;
import javax.validation.constraints.*;

@RestController
@Validated
@Tag(name = "每日资金对账")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(
        value = "/api/v1/admin/operators/{tenantId}/reconciliation/{day}",
        produces = "application/json")
public class ReconciliationController {
    private final DailyReconciliation service;

    ReconciliationController(DailyReconciliation service) {
        this.service = service;
    }

    @GetMapping
    @Operation(
            summary = "查询每日资金对账",
            description =
                    "北京时间交易日。运营商可对账充电收退款和会员实付，会员流水可回查购买快照，站点仅含本站充电流水。汇总覆盖全日，明细可仅看差异并分页。金额以元为单位。")
    public ApiResponse<DailyReconciliation.Report> dailyReconciliation(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam(required = false) Long stationId,
            @RequestParam(defaultValue = "false") boolean differencesOnly,
            @RequestParam(defaultValue = "1") @Min(1) @Max(1000000) int page,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                service.report(
                        (Long) actor.getPrincipal(),
                        tenantId,
                        day,
                        stationId,
                        differencesOnly,
                        page,
                        size));
    }

    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "413",
            description = "账单文件超过大小限制",
            content =
                    @io.swagger.v3.oas.annotations.media.Content(
                            schema =
                                    @io.swagger.v3.oas.annotations.media.Schema(
                                            ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "导入后的账单版本",
            useReturnTypeSchema = true)
    @PostMapping(value = "/statement", consumes = "multipart/form-data")
    @Operation(
            summary = "导入支付宝日交易明细",
            description =
                    "运营商管理员上传本运营商单日充电与会员交易明细 CSV，最多 1 MiB、5000 笔。expectedRevision 首次为"
                            + " 0，替换时使用查询到的版本。相同文件可重试。")
    public ApiResponse<Integer> importDailyStatement(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam @Min(0) int expectedRevision,
            @RequestPart("file") MultipartFile file) {
        return ApiResponse.success(
                service.importFile(
                        (Long) actor.getPrincipal(), tenantId, day, expectedRevision, file));
    }

    public static class Decision {
        @NotNull
        @Pattern(regexp = "PAYMENT|REFUND")
        public String kind;

        @NotBlank
        @Size(max = 64)
        public String number;

        @NotNull
        @Pattern(regexp = "[0-9a-f]{64}")
        public String evidenceHash;

        @NotBlank
        @Size(max = 200)
        public String note;
    }

    @PostMapping("/reviews")
    @Operation(summary = "记录资金差异处理结果", description = "按当前明细的证据摘要提交处理说明，保存操作人、时间和两侧流水快照。原支付及退款流水保留。")
    public ApiResponse<Void> reviewDailyDifference(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
            @Valid @RequestBody Decision decision) {
        service.review((Long) actor.getPrincipal(), tenantId, day, decision);
        return ApiResponse.success(null);
    }

    @GetMapping("/reviews")
    @Operation(summary = "查询资金差异处理历史", description = "运营商管理员按日分页查询，含更换账单前的处理依据。")
    public ApiResponse<List<DailyReconciliation.ReviewRecord>> dailyReviewHistory(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
            @RequestParam(defaultValue = "1") @Min(1) @Max(1000000) int page,
            @RequestParam(defaultValue = "30") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                service.history((Long) actor.getPrincipal(), tenantId, day, page, size));
    }
}
