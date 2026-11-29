package com.starcharge.server.payment;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.payment.MembershipPurchases.*;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.validation.Valid;
import javax.validation.constraints.*;

@RestController
@Validated
@Tag(name = "会员购买与续费")
@SecurityRequirement(name = "ownerBearer")
@RequestMapping(value = "/api/v1/owners/membership-purchases", produces = "application/json")
public class MembershipPurchaseController {
    private final MembershipPurchases purchases;
    private final MembershipPayments payments;

    MembershipPurchaseController(MembershipPurchases purchases, MembershipPayments payments) {
        this.purchases = purchases;
        this.payments = payments;
    }

    @PostMapping
    @Operation(
            summary = "创建会员购买单",
            description =
                    "按车主和 requestId 去重，expectedRevision 取已上架套餐版本。价格、有效天数和权益采用下单快照。版本已变更或套餐已下架返回"
                        + " 409。")
    public ApiResponse<MemberPurchase> createMembershipPurchase(
            @Parameter(hidden = true) Authentication actor,
            @Valid @RequestBody PurchaseRequest request) {
        return ApiResponse.success(purchases.create((long) actor.getPrincipal(), request));
    }

    @GetMapping
    @Operation(
            summary = "查询我的会员与购买记录",
            description = "按运营商返回当前生效的权益和总到期时间。购买单按新到旧分页，beforeId 取上页 nextBeforeId。")
    public ApiResponse<MembershipHistory> myMembershipPurchases(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(purchases.history((long) actor.getPrincipal(), beforeId, size));
    }

    @GetMapping("/{purchaseNo}")
    @Operation(summary = "查看我的会员购买单", description = "返回本人的购买快照、实际支付状态和已发放的权益起止时间。")
    public ApiResponse<MemberPurchase> membershipPurchaseDetail(
            @Parameter(hidden = true) Authentication actor, @PathVariable String purchaseNo) {
        return ApiResponse.success(purchases.detail((long) actor.getPrincipal(), purchaseNo));
    }

    @PostMapping("/{purchaseNo}/payment")
    @Operation(
            summary = "发起会员支付宝沙箱付款",
            description = "使用该购买单的签约商户、订单号和锁定金额。未配置沙箱返回 503，已付款时直接返回原单。")
    public ApiResponse<MembershipPayments.MembershipCheckout> payMembershipPurchase(
            @Parameter(hidden = true) Authentication actor, @PathVariable String purchaseNo) {
        return ApiResponse.success(payments.checkout((long) actor.getPrincipal(), purchaseNo));
    }

    @PostMapping("/{purchaseNo}/payment/query")
    @Operation(summary = "核对会员付款与开通结果", description = "核对渠道回包或已入账记录。同一购买单只发放一次，续费从同运营商已有期限末尾开始。")
    public ApiResponse<MemberPurchase> queryMembershipPayment(
            @Parameter(hidden = true) Authentication actor, @PathVariable String purchaseNo) {
        return ApiResponse.success(payments.query((long) actor.getPrincipal(), purchaseNo));
    }
}
