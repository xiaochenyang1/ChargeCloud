package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@Tag(name = "充电设备")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/devices", produces = "application/json")
public class DeviceRegistryController {
    private final EquipmentRegistry registry;
    public DeviceRegistryController(EquipmentRegistry registry) { this.registry = registry; }

    @GetMapping
    @Operation(summary = "查询站点充电设备")
    public ApiResponse<EquipmentRegistry.Page<EquipmentRegistry.Device>> listDevices(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(registry.devices((Long) user.getPrincipal(), stationId, afterId, size));
    }

    @PostMapping
    @Operation(summary = "登记充电设备", description = "设备编号全平台唯一。运营商管理员及获配该站的站长可建档。")
    public ApiResponse<EquipmentRegistry.Device> registerDevice(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @RequestBody @Valid NewDevice body) {
        return ApiResponse.success(registry.register((Long) user.getPrincipal(), stationId, body));
    }

    @GetMapping("/{deviceId}")
    @Operation(summary = "查看充电设备详情")
    public ApiResponse<EquipmentRegistry.Device> getDevice(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId) {
        return ApiResponse.success(registry.detail((Long) user.getPrincipal(), stationId, deviceId));
    }

    @PutMapping("/{deviceId}")
    @Operation(summary = "编辑充电设备资料")
    public ApiResponse<EquipmentRegistry.Device> updateDevice(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId, @RequestBody @Valid DeviceDetails body) {
        return ApiResponse.success(registry.editDevice((Long) user.getPrincipal(), stationId, deviceId, body));
    }

    @PutMapping("/{deviceId}/maintenance")
    @Operation(summary = "设置设备维护模式", description = "本运营商管理员及获授权站长可设置。维护开始后不接受新订单，已有订单继续原流程；重复设置相同状态不重复写操作审计。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "更新后的设备", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "维护开关必填或请求参数无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "设备不存在、不属于本站或无本站权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<EquipmentRegistry.Device> setDeviceMaintenance(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId, @RequestBody @Valid DeviceMaintenance body) {
        return ApiResponse.success(registry.setMaintenance((Long) user.getPrincipal(), stationId, deviceId, body.enabled));
    }

    public static class DeviceMaintenance {
        @NotNull @Schema(description = "开启维护为 true，解除维护为 false") public Boolean enabled;
    }

    public static class DeviceDetails {
        @NotBlank @Size(max = 128) public String name;
        @Size(max = 128) public String manufacturer;
        @Size(max = 128) public String model;
    }
    public static class NewDevice extends DeviceDetails {
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") public String deviceCode;
    }
}
