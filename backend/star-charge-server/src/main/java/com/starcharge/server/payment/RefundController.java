package com.starcharge.server.payment;

import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.UUID;

import javax.validation.Valid;
import javax.validation.constraints.*;

@RestController
@Validated
@RequestMapping(value = "/api/v1", produces = "application/json")
@Tag(name = "充电订单退款")
public class RefundController {
    private final RefundLedger ledger;

    RefundController(RefundLedger ledger) {
        this.ledger = ledger;
    }

    public static class RefundApplication {
        @NotNull public UUID requestId;

        @NotNull
        @DecimalMin("0.01")
        @Digits(integer = 22, fraction = 2)
        public BigDecimal amount;

        @NotBlank
        @Size(max = 200)
        public String reason;
    }

    public static class RefundDecision {
        @NotNull public Boolean approve;

        @NotBlank
        @Size(max = 200)
        public String note;
    }

    @PostMapping("/owners/orders/{orderNo}/refunds")
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "申请充电订单原路退款", description = "相同请求编号可安全重试，累计申请金额受原支付流水可退额度限制。")
    public ApiResponse<RefundLedger.RefundItem> applyRefund(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable String orderNo,
            @Valid @RequestBody RefundApplication body) {
        return ApiResponse.success(ledger.apply((Long) actor.getPrincipal(), orderNo, body));
    }

    @GetMapping("/owners/orders/{orderNo}/refunds")
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "查看我的退款记录和可退金额")
    public ApiResponse<RefundLedger.RefundHistory> myRefunds(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable String orderNo,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                ledger.owner(
                        (Long) actor.getPrincipal(),
                        orderNo,
                        beforeId == null ? Long.MAX_VALUE : beforeId,
                        size));
    }

    @GetMapping("/admin/stations/{stationId}/billing/{orderNo}/refunds")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "查看站点订单退款明细")
    public ApiResponse<RefundLedger.RefundHistory> stationRefunds(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @PathVariable String orderNo,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                ledger.station(
                        (Long) actor.getPrincipal(),
                        stationId,
                        orderNo,
                        beforeId == null ? Long.MAX_VALUE : beforeId,
                        size));
    }

    @GetMapping("/admin/stations/{stationId}/refunds/pending")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "查询本站待审核退款")
    public ApiResponse<RefundLedger.RefundPage> pendingRefunds(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                ledger.pending(
                        (Long) actor.getPrincipal(),
                        stationId,
                        beforeId == null ? Long.MAX_VALUE : beforeId,
                        size));
    }

    @PostMapping("/admin/stations/{stationId}/refunds/{refundNo}/review")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "审核站点订单退款申请", description = "运营商管理员批准或驳回。批准后后台使用固定退款单号向原支付宝交易提交并核对结果。")
    public ApiResponse<RefundLedger.RefundItem> reviewRefund(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @PathVariable String refundNo,
            @Valid @RequestBody RefundDecision body) {
        return ApiResponse.success(
                ledger.review((Long) actor.getPrincipal(), stationId, refundNo, body));
    }
}
