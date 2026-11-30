package com.starcharge.server.admin;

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
@Tag(name = "站点充电优惠券")
@RequestMapping(value = "/api/v1", produces = "application/json")
public class CouponController {
    private final ChargingCoupons coupons;

    CouponController(ChargingCoupons coupons) {
        this.coupons = coupons;
    }

    @GetMapping("/owners/coupons")
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "查询我的充电优惠券", description = "包含适用站点、门槛、有效期及核销订单，按发券先后倒序分页。")
    public ApiResponse<ChargingCoupons.Page> ownerCoupons(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(coupons.list((Long) actor.getPrincipal(), beforeId, size));
    }

    @PostMapping("/admin/stations/{stationId}/billing/{orderNo}/coupons")
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "向本站订单车主发放充电券", description = "同一请求编号重试返回原券。适用站点和车主从已结束订单确定。")
    public ApiResponse<ChargingCoupons.Coupon> issueChargingCoupon(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long stationId,
            @PathVariable String orderNo,
            @Valid @RequestBody Issue body) {
        return ApiResponse.success(
                coupons.issue((Long) actor.getPrincipal(), stationId, orderNo, body));
    }

    public static class CouponTerms {
        @NotNull public UUID requestId;

        @NotBlank
        @Size(max = 64)
        public String name;

        @NotNull
        @DecimalMin("0.01")
        @Digits(integer = 8, fraction = 2)
        public BigDecimal amount;

        @NotNull
        @DecimalMin("0")
        @Digits(integer = 8, fraction = 2)
        public BigDecimal minimumAmount;
    }

    public static class Issue extends CouponTerms {
        @NotNull
        @Min(1)
        @Max(3650)
        public Integer validDays;
    }
}
