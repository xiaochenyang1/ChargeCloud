package com.starcharge.server.station;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@Tag(name = "公开站点")
public class StationController {
    private final StationService service;

    public StationController(StationService service) {
        this.service = service;
    }

    @GetMapping(value = "/api/v1/stations", produces = "application/json")
    @Operation(operationId = "listPublicStations", summary = "浏览公开站点", description = "匿名访问。仅展示已启用运营商下已发布且营业的站点。")
    public ApiResponse<StationPage<PublicStation>> list(
            @RequestParam(name = "afterId", defaultValue = "0") @Min(0) long afterId,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(service.list(afterId, size));
    }
}
