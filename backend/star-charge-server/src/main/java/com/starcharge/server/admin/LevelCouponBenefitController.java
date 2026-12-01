package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "会员等级领券权益")
@RequestMapping(value = "/api/v1", produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "操作成功", useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "路径、分页或权益配置参数无效", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要对应身份的有效令牌", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class LevelCouponBenefitController {
    private final LevelCouponBenefits benefits;

    LevelCouponBenefitController(LevelCouponBenefits benefits) { this.benefits = benefits; }

    public static class ConfigureLevelBenefit {
        @NotNull @Min(0) @Max(2147483646) @Digits(integer = 10, fraction = 0)
        @Schema(type = "integer", description = "站点活动列表中的 benefitRevision")
        public BigDecimal expectedRevision;
        @NotNull @Min(0) @Max(2147483647) @Digits(integer = 10, fraction = 0)
        @Schema(type = "integer", description = "所选等级说明版本；撤回时不校验")
        public BigDecimal guideRevision;
        @NotNull @Min(0) @Max(20) @Digits(integer = 2, fraction = 0)
        @Schema(type = "integer", description = "1–20 为最低等级序号；0 撤回且不会转回普通活动")
        public BigDecimal minRank;
    }

    @PutMapping("/admin/stations/{stationId}/coupon-campaigns/{campaignId}/level-benefit")
    @Operation(summary = "设置站点活动的等级领券权益", description = "仅所属运营商管理员。启用时须为公开营业站点的开放活动，并基于最新等级说明。之后跟随该运营商同序号的最新门槛；撤回只停止新领。普通活动绑定后不再公开领取。")
    @SecurityRequirement(name = "adminBearer")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点或活动不存在或未授权", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "配置版本、等级说明或活动状态不允许此次操作", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<CouponCampaigns.Campaign> configureLevelBenefit(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long campaignId, @Valid @RequestBody ConfigureLevelBenefit body) {
        return ApiResponse.success(benefits.configure((Long) actor.getPrincipal(), stationId, campaignId,
                body.expectedRevision.intValueExact(), body.guideRevision.intValueExact(), body.minRank.intValueExact()));
    }

    @GetMapping("/owners/operators/{tenantId}/level-benefits")
    @Operation(summary = "查询我在该运营商的等级领券权益", description = "按活动编号倒序分页，仅含在领取期内且最低等级仍公开的权益。标明已领、已领完、等级不足或可领取；使用现有站点券领取接口领取。")
    @SecurityRequirement(name = "ownerBearer")
    public ApiResponse<LevelCouponBenefits.LevelOfferPage> ownerLevelBenefits(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(benefits.list((Long) actor.getPrincipal(), tenantId, beforeId, size));
    }
}
