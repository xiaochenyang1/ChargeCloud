package com.starcharge.server.station;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.admin.StationPricing;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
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
import javax.validation.constraints.Pattern;
import javax.validation.constraints.Size;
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
    private static final String GUN_FILTER = "最少空闲枪数，0 表示不限制；同时填功率时，只有达到该功率的空闲枪计数。";
    private static final String POWER_FILTER = "空闲枪最低额定功率（kW，最多两位小数），0 表示不限制。只填功率时至少须有 1 把空闲枪达标。";
    private static final String REGION_FILTER = "六位省、市或区县编号，省略不限。省市包含下属区划；可唯一识别的旧城市名只参与省市级筛选。";
    private static final String PRICE_ASC = "PRICE_ASC";
    private static final String SORT_PATTERN = "^" + PRICE_ASC + "$";
    private static final String PRICE_SORT = "填 PRICE_ASC 按北京时间的当前电费加服务费升序，未定价在后。";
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

    @GetMapping(value = "/api/v1/stations/{stationId}/details", produces = "application/json")
    @Operation(operationId = "getPublicStationDetails", summary = "查看公开站点详情",
            description = "匿名访问。仅展示已启用运营商下已发布且营业的站点。返回营业资料、交流（ac）与直流（dc）枪位汇总及北京时间当前费率。无生效费率时 currentPrice 为 null，空闲状态不代表预留枪位。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "公开站点详情", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或未公开",
            content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<PublicStationDetail>> detail(@PathVariable @Min(1) long stationId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.detail(stationId)));
    }

    @GetMapping(value = "/api/v1/stations", produces = "application/json")
    @Operation(operationId = "listPublicStations", summary = "浏览公开站点",
            description = "匿名访问。仅展示已启用运营商下已发布且营业的站点。枪位概况不预留枪位；筛选先于分页。默认按站点编号；按价格排序时同价按编号，续页沿用首屏计价时刻，10 分钟内使用价格游标。")
    public ResponseEntity<ApiResponse<StationDirectoryPage>> list(
            @RequestParam(name = "afterId", defaultValue = "0") @Min(0) long afterId,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size,
            @Parameter(description = GUN_FILTER) @RequestParam(name = "minAvailableGuns", defaultValue = "0") @Min(0) @Max(100) int minAvailableGuns,
            @Parameter(description = POWER_FILTER) @RequestParam(name = "minPowerKw", defaultValue = "0")
            @DecimalMin("0") @DecimalMax("99999.99") @Digits(integer = 5, fraction = 2) BigDecimal minPowerKw,
            @Parameter(description = REGION_FILTER) @RequestParam(name = "regionCode", required = false)
            @Pattern(regexp = "^[0-9]{6}$") String regionCode,
            @Parameter(description = PRICE_SORT) @RequestParam(name = "sort", required = false)
            @Pattern(regexp = SORT_PATTERN) String sort,
            @Parameter(description = "价格排序续页时传上页的 nextPriceCursor，afterId 须省略或为 0")
            @RequestParam(name = "priceCursor", required = false) @Size(min = 1, max = StationPriceOrder.CURSOR_LENGTH) String priceCursor) {
        boolean byPrice = PRICE_ASC.equals(sort);
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (byPrice) response.cacheControl(CacheControl.noStore());
        return response.body(ApiResponse.success(service.list(afterId, size, minAvailableGuns, minPowerKw, regionCode, byPrice, priceCursor)));
    }

    @PostMapping(value = "/api/v1/stations/nearby", consumes = "application/json", produces = "application/json")
    @Operation(operationId = "findNearbyStations", summary = "查询附近公开站点",
            description = "匿名只读查询。使用 WGS84 坐标，返回 20 公里内最多 20 个符合筛选的公开营业站点。默认按直线距离、站点编号；按价格排序时，同价按直线距离、站点编号。排序先于取前 20 条。查询坐标不保存，响应不缓存。")
    public ResponseEntity<ApiResponse<List<NearbyStation>>> nearby(@RequestBody @Valid NearbyStationQuery query) {
        Integer minAvailableGuns = query.minAvailableGuns == null ? null : query.minAvailableGuns.intValueExact();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.nearby(query.longitude, query.latitude, minAvailableGuns, query.minPowerKw,
                        query.regionCode, PRICE_ASC.equals(query.sort))));
    }

    public static class NearbyStationQuery {
        @NotNull @DecimalMin("-180") @DecimalMax("180") @Digits(integer = 3, fraction = 6)
        @Schema(description = "WGS84 经度，最多 6 位小数", example = "120.15507")
        public BigDecimal longitude;

        @NotNull @DecimalMin("-90") @DecimalMax("90") @Digits(integer = 2, fraction = 6)
        @Schema(description = "WGS84 纬度，最多 6 位小数", example = "30.27408")
        public BigDecimal latitude;

        @Min(0) @Max(100) @Digits(integer = 3, fraction = 0)
        @Schema(description = GUN_FILTER, type = "integer", format = "int32", defaultValue = "0")
        public BigDecimal minAvailableGuns;

        @DecimalMin("0") @DecimalMax("99999.99") @Digits(integer = 5, fraction = 2)
        @Schema(description = POWER_FILTER, defaultValue = "0")
        public BigDecimal minPowerKw;

        @Pattern(regexp = "^[0-9]{6}$")
        @Schema(description = REGION_FILTER, example = "330100")
        public String regionCode;

        @Pattern(regexp = SORT_PATTERN)
        @Schema(description = PRICE_SORT)
        public String sort;
    }
}
