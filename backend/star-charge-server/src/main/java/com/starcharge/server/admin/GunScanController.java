package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "车主扫码")
public class GunScanController {
    private final EquipmentRegistry registry;
    public GunScanController(EquipmentRegistry registry) { this.registry = registry; }

    @GetMapping(value = "/api/v1/scan/guns/{token}", produces = "application/json")
    @Operation(summary = "扫码查看充电枪资料", description = "仅展示启用运营商旗下、已发布且营业站点的枪位资料。currentPrice 返回查询时刻的电费和服务费单价（元/kWh），尚无生效版本时为 null。")
    public ApiResponse<EquipmentRegistry.ScannedGun> scanGun(@PathVariable String token) {
        return ApiResponse.success(registry.scan(token));
    }
}
