package com.starcharge.server.admin;

import com.starcharge.server.admin.DeviceRuntimeHistory.Group;
import com.starcharge.server.admin.DeviceRuntimeHistory.RuntimeHistoryPage;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.Size;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@Tag(name = "站点设备运行历史")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/devices/{deviceId}/runtime-history", produces = MediaType.APPLICATION_JSON_VALUE)
public class DeviceRuntimeHistoryController {
    private final DeviceRuntimeHistory history;

    DeviceRuntimeHistoryController(DeviceRuntimeHistory history) { this.history = history; }

    @GetMapping
    @Operation(summary = "查询站点设备运行历史", description = "查询指定设备的既有会话起止、有效计量采样、告警发生和恢复或核实记录。"
            + "按事件的北京时间自然日筛选，含起止日最多 31 天；不补齐未采集数据，不代表实时状态。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "设备历史事件倒序分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "筛选条件无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "无本站权限，或站点/设备不存在或不匹配", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<RuntimeHistoryPage>> listDeviceRuntimeHistory(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Group group,
            @Parameter(description = "完整枪号；筛选时不返回无枪号的整桩告警")
            @RequestParam(required = false) @Size(min = 1, max = 32) String gunNo,
            @RequestParam(required = false) @Size(min = 1, max = 64) String before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(history.list(
                (Long) actor.getPrincipal(), stationId, deviceId, from, to, group, gunNo, before, size)));
    }
}
