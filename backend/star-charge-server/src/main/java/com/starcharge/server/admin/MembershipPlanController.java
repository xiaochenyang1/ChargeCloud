package com.starcharge.server.admin;

import com.starcharge.server.admin.MembershipPlans.*;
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
@Tag(name = "运营商会员套餐")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(
        value = "/api/v1/admin/operators/{tenantId}/membership-plans",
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
        description = "套餐或运营商不存在或未获授权",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class MembershipPlanController {
    private final MembershipPlans plans;

    MembershipPlanController(MembershipPlans plans) {
        this.plans = plans;
    }

    @GetMapping
    @Operation(summary = "查询运营商会员套餐", description = "按 ID 升序分页，包含草稿和已上架套餐。")
    public ApiResponse<MemberPlanPage> listManagedMembershipPlans(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                plans.managed((Long) actor.getPrincipal(), tenantId, afterId, size));
    }

    @PostMapping
    @Operation(
            summary = "创建会员套餐草稿",
            description =
                    "按运营商和 requestId 去重。giftPoints 为固定赠分；可用 giftCoupon 配置每笔实付赠送的一张本站券，只能选择本运营商已发布且营业的站点。")
    public ApiResponse<MemberPlan> createMembershipPlan(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @Valid @RequestBody NewMemberPlan terms) {
        return ApiResponse.success(plans.create((Long) actor.getPrincipal(), tenantId, terms));
    }

    @PutMapping("/{id}")
    @Operation(
            summary = "修改会员套餐内容",
            description =
                    "提交 expectedRevision。giftPoints 省略或空保留，显式 0 关闭赠分。giftCoupon 省略保留，显式 null 取消赠券。修改只影响新的购买单，版本过期返回 409。")
    public ApiResponse<MemberPlan> editMembershipPlan(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable long id,
            @RequestParam @Min(1) int expectedRevision,
            @Valid @RequestBody PlanTerms terms) {
        return ApiResponse.success(
                plans.edit((Long) actor.getPrincipal(), tenantId, id, expectedRevision, terms));
    }

    @PutMapping("/{id}/publication")
    @Operation(summary = "上架或下架会员套餐", description = "published 为目标上架状态。版本过期返回 409。")
    public ApiResponse<MemberPlan> publishMembershipPlan(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable long tenantId,
            @PathVariable long id,
            @RequestParam @Min(1) int expectedRevision,
            @RequestParam boolean published) {
        return ApiResponse.success(
                plans.publish(
                        (Long) actor.getPrincipal(), tenantId, id, expectedRevision, published));
    }
}
