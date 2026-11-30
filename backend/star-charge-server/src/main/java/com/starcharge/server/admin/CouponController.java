package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.Schema;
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
    @Operation(
            summary = "查询我的充电优惠券",
            description = "按发券倒序返回站点、来源及核销订单。可用 membershipPurchaseNo 只看本人指定会员购买单的赠券。")
    public ApiResponse<ChargingCoupons.Page> ownerCoupons(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(required = false) @Pattern(regexp = "M[0-9a-f]{32}")
                    String membershipPurchaseNo,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                coupons.list((Long) actor.getPrincipal(), beforeId, size, membershipPurchaseNo));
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

    public enum CouponType {
        FIXED,
        DISCOUNT;

        @JsonCreator
        public static CouponType fromWire(String value) {
            return valueOf(value);
        }

        static CouponType forPercent(Integer percent) {
            return percent == null ? FIXED : DISCOUNT;
        }
    }

    public static class CouponBenefitTerms {
        @NotBlank
        @Size(max = 64)
        public String name;

        @Schema(defaultValue = "FIXED", description = "不传时为固定面额券；DISCOUNT 为按支付比例打折")
        public CouponType couponType = CouponType.FIXED;

        @Schema(nullable = true, description = "固定券面额（元），与 payPercent 二选一")
        @DecimalMin("0.01")
        @Digits(integer = 8, fraction = 2)
        public BigDecimal amount;

        @Min(1)
        @Max(99)
        @Digits(integer = 2, fraction = 0)
        @Schema(type = "integer", nullable = true, description = "折扣券的支付百分比，80 表示八折")
        public BigDecimal payPercent;

        @NotNull
        @DecimalMin("0")
        @Digits(integer = 8, fraction = 2)
        public BigDecimal minimumAmount;

        @JsonIgnore
        @AssertTrue(message = "固定券只能填写面额，折扣券只能填写支付比例")
        public boolean isBenefitValid() {
            return (couponType == CouponType.FIXED && amount != null && payPercent == null)
                    || (couponType == CouponType.DISCOUNT && amount == null && payPercent != null);
        }

        boolean matchesBenefit(BigDecimal storedAmount, Integer storedPercent) {
            return couponType == CouponType.forPercent(storedPercent)
                    && (storedPercent == null
                            ? amount.compareTo(storedAmount) == 0
                            : payPercent.intValueExact() == storedPercent);
        }
    }

    public static class CouponTerms extends CouponBenefitTerms {
        @NotNull public UUID requestId;
    }

    public static class Issue extends CouponTerms {
        @NotNull
        @Min(1)
        @Max(3650)
        public Integer validDays;
    }
}
