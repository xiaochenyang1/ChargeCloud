package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "运营商成长值规则")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(
        value = "/api/v1/admin/operators/{tenantId}/growth-rules",
        produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "200",
        description = "操作成功",
        useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "401",
        description = "需要后台令牌",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "404",
        description = "运营商不存在或未获授权",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class GrowthRuleController {
    private final GrowthRules rules;

    GrowthRuleController(GrowthRules rules) {
        this.rules = rules;
    }

    @GetMapping
    @Operation(summary = "查看本运营商的成长值规则", description = "未配置时返回版本 0、倍率 0。成长值独立于积分及付费套餐。")
    public ApiResponse<GrowthRules.GrowthSettings> getGrowthRules(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long tenantId) {
        return ApiResponse.success(rules.managed((Long) actor.getPrincipal(), tenantId));
    }

    @PutMapping
    @Operation(summary = "发布或暂停本运营商的成长值规则", description = "发布后立即适用于新确认的充电实付；同号同条款重试返回原版本。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "409",
            description = "基线已过期或请求号被复用",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<GrowthRules.GrowthRule> publishGrowthRule(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @Valid @RequestBody GrowthRules.PublishGrowthRule request) {
        return ApiResponse.success(rules.publish((Long) actor.getPrincipal(), tenantId, request));
    }
}
