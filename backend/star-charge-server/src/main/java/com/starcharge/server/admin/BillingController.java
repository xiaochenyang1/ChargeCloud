package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

import javax.validation.Valid;
import javax.validation.constraints.*;

@RestController
@Validated
@Tag(name = "充电账单与核账")
@RequestMapping(value = "/api/v1", produces = "application/json")
public class BillingController {
    private final ChargingBills bills;

    BillingController(ChargingBills bills) {
        this.bills = bills;
    }

    @GetMapping("/owners/orders/{orderNo}/bill")
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "查看我的分段充电账单")
    public ApiResponse<ChargingBills.Detail> ownerBill(
            @Parameter(hidden = true) Authentication actor, @PathVariable String orderNo) {
        return ApiResponse.success(bills.owner((Long) actor.getPrincipal(), orderNo));
    }

    @GetMapping("/admin/stations/{stationId}/billing")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "查询本站已结束订单和核账进度")
    public ApiResponse<ChargingBills.Page> stationBills(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                bills.list((Long) actor.getPrincipal(), stationId, beforeId, size));
    }

    @GetMapping("/admin/stations/{stationId}/billing/{orderNo}")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "查看站点账单及核账依据")
    public ApiResponse<ChargingBills.Review> billReview(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @PathVariable String orderNo) {
        return ApiResponse.success(bills.review((Long) actor.getPrincipal(), stationId, orderNo));
    }

    @PostMapping("/admin/stations/{stationId}/billing/{orderNo}/evidence")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "补录表计依据并复核账单", description = "由运营商管理员提交会话证据，系统按原费率重新核算。已出账的订单锁定金额和明细。")
    public ApiResponse<ChargingBills.Review> correctBill(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @PathVariable String orderNo,
            @Valid @RequestBody Correction body) {
        return ApiResponse.success(
                bills.correct((Long) actor.getPrincipal(), stationId, orderNo, body));
    }

    public static class Correction {
        @NotNull
        @Pattern(regexp = "START|END|READING|EXCLUDE")
        public String kind;

        @Positive @NotNull public Long at;

        @Digits(integer = 13, fraction = 3)
        @DecimalMin("0")
        public BigDecimal meterKwh;

        @NotBlank
        @Size(max = 300)
        public String sourceNote;
    }
}
