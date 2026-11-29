package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@Tag(name = "充电枪管理")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/devices/{deviceId}/guns", produces = "application/json")
public class GunRegistryController {
    private final EquipmentRegistry registry;
    public GunRegistryController(EquipmentRegistry registry) { this.registry = registry; }

    @GetMapping
    @Operation(summary = "查询设备下的充电枪")
    public ApiResponse<EquipmentRegistry.Page<EquipmentRegistry.Gun>> listGuns(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId,
            @RequestParam(defaultValue = "0") @Min(0) long afterId, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(registry.guns((Long) user.getPrincipal(), stationId, deviceId, afterId, size));
    }

    @PostMapping
    @Operation(summary = "登记充电枪并绑定二维码", description = "枪号在同一设备内唯一。每把枪使用固定的扫码标识。")
    public ApiResponse<EquipmentRegistry.Gun> registerGun(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId, @RequestBody @Valid NewGun body) {
        return ApiResponse.success(registry.registerGun((Long) user.getPrincipal(), stationId, deviceId, body));
    }

    @PutMapping("/{gunId}")
    @Operation(summary = "编辑充电枪类型和功率")
    public ApiResponse<EquipmentRegistry.Gun> updateGun(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long deviceId,
            @PathVariable @Min(1) long gunId, @RequestBody @Valid GunDetails body) {
        return ApiResponse.success(registry.editGun((Long) user.getPrincipal(), stationId, deviceId, gunId, body));
    }

    public static class GunDetails {
        @NotNull @Pattern(regexp = "AC|DC") public String connectorType;
        @NotNull @DecimalMin("0.01") @Digits(integer = 5, fraction = 2) public BigDecimal maxPowerKw;
    }
    public static class NewGun extends GunDetails {
        @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{1,32}") public String gunNo;
    }
}
