package com.starcharge.server.admin;

import com.starcharge.server.admin.OperationsDashboard.OperationsOverview;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "运营工作台")
@SecurityRequirement(name = "adminBearer")
public class OperationsDashboardController {
    private final OperationsDashboard dashboard;

    OperationsDashboardController(OperationsDashboard dashboard) { this.dashboard = dashboard; }

    @GetMapping(value = "/api/v1/admin/operations-dashboard", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询运营工作台", description = "仅汇总当前账号获授权的站点，未获任何站点授权时返回空排行和零值。"
            + "北京时间，含起止日，最多 31 天。复用站点运营统计口径，空白日补零；净收款排行不限制区间总计。设备概况取查询时状态。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "区间汇总、每日趋势、净收款排行和当前设备概况", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期无效或范围超过 31 天",
            content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效的后台令牌",
            content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OperationsOverview>> getOperationsDashboard(@Parameter(hidden = true) Authentication actor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(dashboard.overview((Long) actor.getPrincipal(), from, to)));
    }
}
