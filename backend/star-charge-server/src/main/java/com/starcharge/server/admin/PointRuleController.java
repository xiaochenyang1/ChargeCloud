package com.starcharge.server.admin;

import com.starcharge.server.admin.PointRules.*;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "运营商积分规则")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(
        value = "/api/v1/admin/operators/{tenantId}/point-rules",
        produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "200",
        description = "操作成功",
        useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "400",
        description = "参数或生效时间无效",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "401",
        description = "需要有效后台令牌",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "404",
        description = "运营商不存在或未获授权",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class PointRuleController {
    private final PointRules rules;

    PointRuleController(PointRules rules) {
        this.rules = rules;
    }

    @GetMapping
    @Operation(
            summary = "查看当前积分规则及发布历史",
            description = "仅限本运营商管理员。current 为服务端 asOf 时刻的有效规则，默认版本 0 每满一元得一分；发布历史按版本倒序分页。")
    public ApiResponse<PointRulePage> listPointRules(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam(required = false) @Min(1) Integer beforeVersion,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                rules.list((Long) actor.getPrincipal(), tenantId, beforeVersion, size));
    }

    @PostMapping
    @Operation(
            summary = "发布运营商积分规则版本",
            description = "提交最新发布版本及请求号；立即或将来生效，只影响新入账的会员充电实付。相同请求重试返回原版本，退款始终沿用原发分规则。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "409",
            description = "版本过期、请求号冲突或预约时间重复",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<PointRuleVersion> publishPointRule(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @Valid @RequestBody PublishPointRule terms) {
        return ApiResponse.success(rules.publish((Long) actor.getPrincipal(), tenantId, terms));
    }
}
