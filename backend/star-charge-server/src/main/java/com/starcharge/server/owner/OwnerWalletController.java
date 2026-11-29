package com.starcharge.server.owner;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "车主钱包")
@SecurityRequirement(name = "ownerBearer")
@RequestMapping(value = "/api/v1/owners/wallet", produces = "application/json")
public class OwnerWalletController {
    private final OwnerWallet wallet;

    OwnerWalletController(OwnerWallet wallet) {
        this.wallet = wallet;
    }

    @GetMapping
    @Operation(
            summary = "查询我的钱包交易明细",
            description =
                    "按登录车主查询。tenantId 可限定运营商，kind 可筛选充电实付 PAYMENT、会员实付 MEMBERSHIP、优惠 DISCOUNT 或退款 REFUND。summary 为所选运营商各类型累计金额，operators 只列本人有流水的运营商。明细按本地入账时间倒序，翻页时沿用原筛选和 nextCursor。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "钱包汇总、可选运营商及本页交易明细",
            useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "需要有效的车主令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<OwnerWallet.WalletPage> ownerWalletEntries(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(required = false) OwnerWallet.WalletKind kind,
            @RequestParam(required = false) @Size(max = 64) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                wallet.list((Long) actor.getPrincipal(), tenantId, kind, cursor, size));
    }
}
