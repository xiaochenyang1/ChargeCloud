package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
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
@Tag(name = "站点充电优惠券")
@RequestMapping(value = "/api/v1", produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "操作成功", useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要与接口匹配的有效登录令牌",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class CouponCampaignController {
    private static final String ADMIN = "/admin/stations/{stationId}/coupon-campaigns";
    private static final String OWNER = "/owners/coupon-campaigns";
    private final CouponCampaigns campaigns;

    CouponCampaignController(CouponCampaigns campaigns) {
        this.campaigns = campaigns;
    }

    public static class PublishCouponCampaign extends CouponController.CouponTerms {
        @Schema(description = "预留为等级专属活动，配置最低等级前不可领取；省略为普通活动", defaultValue = "false")
        public boolean reserveForLevels;

        @NotNull
        @Min(1)
        @Max(100000)
        @Digits(integer = 6, fraction = 0)
        @Schema(type = "integer", description = "发放总张数")
        public BigDecimal quantity;

        @NotNull
        @Min(1)
        @Max(365)
        @Digits(integer = 3, fraction = 0)
        @Schema(type = "integer", description = "从发布起开放领取的天数")
        public BigDecimal claimDays;

        @NotNull
        @Min(1)
        @Max(3650)
        @Digits(integer = 4, fraction = 0)
        @Schema(type = "integer", description = "每张券从领取起可使用的天数")
        public BigDecimal validDays;
    }

    @GetMapping(ADMIN)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或未获运营商授权",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "查询本站领券活动", description = "仅限所属运营商管理员，按活动编号倒序分页，包含已停止和领完的活动。")
    public ApiResponse<CouponCampaigns.CampaignPage> managedCouponCampaigns(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                campaigns.managed((Long) actor.getPrincipal(), stationId, beforeId, size));
    }

    @PostMapping(ADMIN)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或未获运营商授权",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "发布本站领券活动", description = "每人限领一张。普通活动立即开放；等级专属活动可先预留再配置。同一管理员在本站使用相同 requestId 和原始条款重试只发布一次。")
    public ApiResponse<CouponCampaigns.Campaign> publishCouponCampaign(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @Valid @RequestBody PublishCouponCampaign body) {
        return ApiResponse.success(campaigns.publish((Long) actor.getPrincipal(), stationId, body));
    }

    @PostMapping(ADMIN + "/{campaignId}/close")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "本站活动不存在或未获运营商授权",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @SecurityRequirement(name = "adminBearer")
    @Operation(summary = "停止本站领券活动", description = "停止新的领取，不撤销已领券。可安全重试。")
    public ApiResponse<CouponCampaigns.Campaign> closeCouponCampaign(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @PathVariable @Min(1) long campaignId) {
        return ApiResponse.success(
                campaigns.close((Long) actor.getPrincipal(), stationId, campaignId));
    }

    @GetMapping(OWNER)
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "查询我可领取的站点充电券", description = "仅列出公开营业站点有余量、在领取期内且本人尚未领取的普通活动；等级专属券见我的等级权益。")
    public ApiResponse<CouponCampaigns.CampaignPage> availableCouponCampaigns(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                campaigns.available((Long) actor.getPrincipal(), beforeId, size));
    }

    @PostMapping(OWNER + "/{campaignId}/claim")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "活动不存在或站点不可见",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "活动已领完、已停止、不在领取期内、等级权益不可用或本人等级不足",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "领取站点充电券", description = "普通券和等级券共用此入口。首次领等级券按本站运营商最新公开等级及本人实时成长值校验，不要求购买套餐。重复领取返回本人原券，降级或权益撤回也不重复扣库存。")
    public ApiResponse<ChargingCoupons.Coupon> claimChargingCoupon(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long campaignId) {
        return ApiResponse.success(campaigns.claim((Long) actor.getPrincipal(), campaignId));
    }
}
