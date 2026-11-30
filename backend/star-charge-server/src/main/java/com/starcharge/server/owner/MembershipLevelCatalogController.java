package com.starcharge.server.owner;

import com.starcharge.server.admin.MembershipLevels;
import com.starcharge.server.admin.MembershipLevels.LevelGuidePage;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "车主会员等级说明")
public class MembershipLevelCatalogController {
    private final MembershipLevels levels;

    MembershipLevelCatalogController(MembershipLevels levels) {
        this.levels = levels;
    }

    @GetMapping(value = "/api/v1/membership-levels", produces = "application/json")
    @Operation(
            summary = "浏览运营商已发布的会员等级说明",
            description =
                    "无需登录。按运营商 ID 升序分页，每家返回完整的最新公开版本。可按 tenantId 筛选，未发布、已撤回或已停用时为空；不返回个人等级或成长值。")
    public ApiResponse<LevelGuidePage> listPublicMembershipLevels(
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "10") @Min(1) @Max(20) int size) {
        return ApiResponse.success(levels.catalog(tenantId, afterId, size));
    }
}
