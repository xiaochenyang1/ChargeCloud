package com.starcharge.server.owner;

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

import javax.validation.constraints.Max;
import javax.validation.constraints.Min;

@RestController
@Validated
@Tag(name = "车主会员积分")
@SecurityRequirement(name = "ownerBearer")
@RequestMapping(value = "/api/v1/owners/points", produces = "application/json")
public class OwnerPointsController {
    private final OwnerPoints points;

    OwnerPointsController(OwnerPoints points) {
        this.points = points;
    }

    @GetMapping
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "本人各运营商余额及本页积分明细", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效的车主令牌", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @Operation(
            summary = "查询我的会员充电积分",
            description =
                    "accounts 返回本人各运营商的积分余额，不跨运营商合并。items 按积分流水 ID 倒序，可按 tenantId 筛选，beforeId 续页。EARN 为充电实付发分，REFUND 为退款冲回。余额和积分变化均为整数字符串；amount 是该次实付或退款金额。ruleVersion 和 pointsPerYuan 为原发分版本及每满一元分值，默认版本为 0。")
    public ApiResponse<OwnerPoints.PointPage> ownerChargingPoints(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                points.list((Long) actor.getPrincipal(), tenantId, beforeId, size));
    }
}
