package com.starcharge.server.owner;

import com.starcharge.server.admin.MembershipPlans;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.*;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "车主会员套餐")
public class MembershipCatalogController {
    private final MembershipPlans plans;

    MembershipCatalogController(MembershipPlans plans) {
        this.plans = plans;
    }

    @GetMapping(value = "/api/v1/membership-plans", produces = "application/json")
    @Operation(
            summary = "浏览已上架会员套餐",
            description = "公开目录。可按 tenantId 筛选，游标 afterId 取上页 nextAfterId。仅返回启用运营商的已上架套餐及可筛选运营商。")
    public ApiResponse<MembershipPlans.MemberCatalog> membershipPlanCatalog(
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(plans.catalog(tenantId, afterId, size));
    }
}
