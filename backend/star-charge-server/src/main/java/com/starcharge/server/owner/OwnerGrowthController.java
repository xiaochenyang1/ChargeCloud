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
@Tag(name = "车主会员成长值")
@SecurityRequirement(name = "ownerBearer")
public class OwnerGrowthController {
    private final OwnerGrowth growth;

    OwnerGrowthController(OwnerGrowth growth) {
        this.growth = growth;
    }

    @GetMapping(value = "/api/v1/owners/growth", produces = "application/json")
    @Operation(
            summary = "查询我的成长值与来源明细",
            description =
                    "accounts 为本人所有有流水运营商的余额，items 可按 tenantId 筛选、beforeId 倒序续页。实付及退款均关联原订单和原规则；余额与增减量为整数字符串。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "返回本人余额及明细",
            useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "需要有效车主令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<OwnerGrowth.GrowthPage> getOwnerGrowth(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                growth.list((Long) actor.getPrincipal(), tenantId, beforeId, size));
    }
}
