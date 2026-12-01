package com.starcharge.server.admin;

import com.starcharge.server.admin.DeviceAlarms.*;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "站点设备告警")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/device-alarms", produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "操作成功", useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "筛选、分页或处理参数无效", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点或告警不存在，或未获授权", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class DeviceAlarmController {
    private final DeviceAlarms alarms;

    DeviceAlarmController(DeviceAlarms alarms) {
        this.alarms = alarms;
    }

    @GetMapping
    @Operation(summary = "分页查看本站设备告警", description = "所属运营商管理员或本站站长；按告警编号倒序，可按类型和处理状态筛选，含充电会话异常和启停指令超时。")
    public ApiResponse<AlarmPage> listDeviceAlarms(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(required = false) Kind kind, @RequestParam(required = false) Workflow state) {
        return ApiResponse.success(alarms.list((Long) actor.getPrincipal(), stationId, beforeId, size, kind, state));
    }

    @GetMapping("/{alarmId}")
    @Operation(summary = "查看设备告警及处理记录", description = "设备恢复或订单核实结果独立于人工处理状态。超时待核实不表示充电失败，也不解除枪位占用。")
    public ApiResponse<AlarmDetail> detailDeviceAlarm(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long alarmId) {
        return ApiResponse.success(alarms.detail((Long) actor.getPrincipal(), stationId, alarmId));
    }

    @PostMapping("/{alarmId}/actions")
    @Operation(summary = "处理或关闭设备告警", description = "PROCESS 将待处理转为处理中；CLOSE 可从待处理或处理中关闭。每次需填写说明，记录操作人和时间；关闭不表示设备恢复或会话已核实。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "告警状态已变化，当前操作不再适用", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<AlarmDetail> actOnDeviceAlarm(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long alarmId,
            @Valid @RequestBody AlarmAction request) {
        return ApiResponse.success(alarms.act((Long) actor.getPrincipal(), stationId, alarmId, request));
    }
}
