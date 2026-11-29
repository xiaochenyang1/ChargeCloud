package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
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

    public static class DeviceDetails {
        @NotBlank @Size(max = 128) public String name;
        @Size(max = 128) public String manufacturer;
        @Size(max = 128) public String model;
    }
    public static class NewDevice extends DeviceDetails {
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") public String deviceCode;
    }
}
