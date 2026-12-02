package com.starcharge.server.admin;

import com.starcharge.server.admin.DeviceOperationLogs.Action;
import com.starcharge.server.admin.DeviceOperationLogs.DeviceOperationPage;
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
@Tag(name = "站点设备操作日志")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/device-operation-logs", produces = MediaType.APPLICATION_JSON_VALUE)
public class DeviceOperationLogController {
    private final DeviceOperationLogs logs;

    DeviceOperationLogController(DeviceOperationLogs logs) { this.logs = logs; }

    @GetMapping
    @Operation(summary = "查询站点设备启停操作日志", description = "运营商管理员和本站获授权的站长可查询现有启停记录。"
            + "按指令请求的北京时间筛选，含起止日最多 31 天。回执为查询时已归档的汇总，不代表实时枪位或供电状态；接口不会下发指令。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "设备启停操作日志分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "筛选条件无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或无本站权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<DeviceOperationPage>> listDeviceOperationLogs(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Action action,
            @Parameter(description = "订单中的设备编号快照；非模糊匹配")
            @RequestParam(required = false) @Size(min = 1, max = 64) String deviceCode,
            @Parameter(description = "上一页返回的 nextBefore")
            @RequestParam(required = false) @Size(min = 1, max = 64) String before,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(
                logs.list((Long) actor.getPrincipal(), stationId, from, to, action, deviceCode, before, size)));
    }
}
