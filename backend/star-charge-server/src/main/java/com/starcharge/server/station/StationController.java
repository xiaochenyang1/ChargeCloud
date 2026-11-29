package com.starcharge.server.station;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.admin.StationPricing;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@Tag(name = "公开站点")
public class StationController {
    private final StationService service;

    private final StationPricing pricing;

    public StationController(StationService service, StationPricing pricing) {
        this.pricing = pricing;
        this.service = service;
    }

    @GetMapping(value = "/api/v1/stations/{stationId}/current-price", produces = "application/json")
    @Operation(summary = "查看站点当前费率", description = "匿名查询公开站点。按北京时间选取当前生效版本和时段，尚无生效版本时 data 为 null。")
    public ApiResponse<StationPricing.CurrentPrice> getPublicStationPrice(@PathVariable @Min(1) long stationId) {
        return ApiResponse.success(pricing.publicPrice(stationId));
    }

    @GetMapping(value = "/api/v1/stations", produces = "application/json")
    @Operation(operationId = "listPublicStations", summary = "浏览公开站点", description = "匿名访问。仅展示已启用运营商下已发布且营业的站点。")
    public ApiResponse<StationPage<PublicStation>> list(
            @RequestParam(name = "afterId", defaultValue = "0") @Min(0) long afterId,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(service.list(afterId, size));
    }
}
