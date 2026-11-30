package com.starcharge.server.owner;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "车主个人会员等级")
@SecurityRequirement(name = "ownerBearer")
public class OwnerMembershipLevelController {
    private final OwnerMembershipLevels levels;

    OwnerMembershipLevelController(OwnerMembershipLevels levels) {
        this.levels = levels;
    }

    @GetMapping(value = "/api/v1/owners/membership-levels", produces = "application/json")
    @Operation(
            summary = "查询我的会员等级与升级进度",
            description = "按运营商 ID 升序返回最新公开说明和本人实付、退款后的成长值判定。无流水按 0；撤回、未发布或停用不返回。只读，不授予付费会员权益。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "当前等级、下一级及尚缺成长值",
            useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "需要有效车主令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<OwnerMembershipLevels.LevelProgressPage> getOwnerMembershipLevels(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "10") @Min(1) @Max(20) int size) {
        return ApiResponse.success(
                levels.list((Long) actor.getPrincipal(), tenantId, afterId, size));
    }
}
