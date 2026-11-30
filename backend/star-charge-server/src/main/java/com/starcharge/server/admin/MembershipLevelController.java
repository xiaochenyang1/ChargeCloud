package com.starcharge.server.admin;

import com.starcharge.server.admin.MembershipLevels.LevelGuide;
import com.starcharge.server.admin.MembershipLevels.PublishLevels;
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
@Tag(name = "运营商会员等级")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(
        value = "/api/v1/admin/operators/{tenantId}/membership-levels",
        produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "200",
        description = "操作成功",
        useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "401",
        description = "需要有效后台令牌",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(
        responseCode = "404",
        description = "运营商不存在或未获授权",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class MembershipLevelController {
    private final MembershipLevels levels;

    MembershipLevelController(MembershipLevels levels) {
        this.levels = levels;
    }

    @GetMapping
    @Operation(summary = "读取运营商当前会员等级说明", description = "仅限本运营商管理员。未配置时 revision=0，levels 为空。")
    public ApiResponse<LevelGuide> getManagedMembershipLevels(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long tenantId) {
        return ApiResponse.success(levels.managed((Long) actor.getPrincipal(), tenantId));
    }

    @PutMapping
    @Operation(
            summary = "发布或撤回运营商会员等级说明",
            description = "按数组顺序发布整组等级，首级门槛为零，后续严格递增；空数组撤回。相同请求号、基线和条款重试返回原版本。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "400",
            description = "参数或等级条款无效",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "409",
            description = "版本过期或请求号已用于其他发布",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<LevelGuide> publishMembershipLevels(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @Valid @RequestBody PublishLevels request) {
        return ApiResponse.success(levels.publish((Long) actor.getPrincipal(), tenantId, request));
    }
}
