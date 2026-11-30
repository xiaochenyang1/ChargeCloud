package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.station.StationPage;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping(value = "/api/v1/admin/stations", produces = "application/json")
@Tag(name = "后台站点")
@SecurityRequirement(name = "adminBearer")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "成功", useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效的后台令牌",
        content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class AdminStationController {
    private final AdminStationService stations;

    public AdminStationController(AdminStationService stations) {
        this.stations = stations;
    }

    @GetMapping
    @Operation(
            operationId = "listAdminStations",
            summary = "查询我的站点",
            description = "默认包含草稿。可按 tenantId 限定运营商、publicOnly 仅选已发布且营业的站点；两项筛选均不扩大原有授权。")
    public ApiResponse<StationPage<AdminStation>> list(
            @Parameter(hidden = true) Authentication user,
            @RequestParam(name = "afterId", defaultValue = "0") @Min(0) long afterId,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) @Min(1) Long tenantId,
            @RequestParam(defaultValue = "false") boolean publicOnly) {
        return ApiResponse.success(
                stations.list((Long) user.getPrincipal(), afterId, size, tenantId, publicOnly));
    }

    @GetMapping("/{id}")
    @Operation(operationId = "getAdminStation", summary = "读取授权站点详情",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
                    description = "站点不存在或超出授权范围",
                    content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid"))))
    public ResponseEntity<ApiResponse<AdminStation>> detail(@Parameter(hidden = true) Authentication user,
            @PathVariable("id") @Min(1) long id) {
        return stationResponse(stations.detail((Long) user.getPrincipal(), id));
    }

    @PutMapping(value = "/{id}/publication", consumes = "application/json")
    @Operation(operationId = "setAdminStationPublication", summary = "设置站点发布状态",
            description = "限该运营商管理员。重复设置同一状态幂等，实际变更写入审计日志。",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404",
                    description = "站点不存在或无发布权限",
                    content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid"))))
    public ResponseEntity<ApiResponse<AdminStation>> publish(@Parameter(hidden = true) Authentication user,
            @PathVariable("id") @Min(1) long id, @Valid @RequestBody PublicationRequest request) {
        return stationResponse(stations.setPublished((Long) user.getPrincipal(), id, request.published));
    }

    private ResponseEntity<ApiResponse<AdminStation>> stationResponse(AdminStation station) {
        if (station == null) {
            return ResponseEntity.status(404).body(ApiResponse.error("STATION_NOT_FOUND", "站点不存在或无操作权限"));
        }
        return ResponseEntity.ok(ApiResponse.success(station));
    }

    public static class PublicationRequest {
        @NotNull
        public Boolean published;
    }
}
