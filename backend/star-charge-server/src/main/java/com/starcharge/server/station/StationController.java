package com.starcharge.server.station;

import com.starcharge.server.common.ApiResponse;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
public class StationController {
    private final StationService service;

    public StationController(StationService service) {
        this.service = service;
    }

    @GetMapping("/api/v1/stations")
    public ApiResponse<StationPage> list(
            @RequestParam(name = "afterId", defaultValue = "0") @Min(0) long afterId,
            @RequestParam(name = "size", defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(service.list(afterId, size));
    }
}
