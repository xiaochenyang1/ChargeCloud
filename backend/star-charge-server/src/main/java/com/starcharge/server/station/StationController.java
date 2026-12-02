package com.starcharge.server.station;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.admin.StationPricing;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.util.List;
import javax.validation.Valid;
import javax.validation.constraints.DecimalMax;
import javax.validation.constraints.DecimalMin;
import javax.validation.constraints.Digits;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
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

    @PostMapping(value = "/api/v1/stations/nearby", consumes = "application/json", produces = "application/json")
    @Operation(operationId = "findNearbyStations", summary = "查询附近公开站点",
            description = "匿名只读查询。使用 WGS84 坐标，返回 20 公里内最多 20 个有有效坐标的公开营业站点，按直线距离、站点编号排序。查询坐标不保存，响应不缓存。")
    public ResponseEntity<ApiResponse<List<NearbyStation>>> nearby(@RequestBody @Valid NearbyStationQuery query) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.nearby(query.longitude, query.latitude)));
    }

    public static class NearbyStationQuery {
        @NotNull @DecimalMin("-180") @DecimalMax("180") @Digits(integer = 3, fraction = 6)
        @Schema(description = "WGS84 经度，最多 6 位小数", example = "120.15507")
        public BigDecimal longitude;

        @NotNull @DecimalMin("-90") @DecimalMax("90") @Digits(integer = 2, fraction = 6)
        @Schema(description = "WGS84 纬度，最多 6 位小数", example = "30.27408")
        public BigDecimal latitude;
    }
}
