package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.StationFaultStatistics.StationFaultReport;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import javax.validation.constraints.Min;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@Tag(name = "站点设备故障统计")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/stations/{stationId}/fault-statistics")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期或站点参数无效，或区间超过 31 天", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或无本站权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class StationFaultStatisticsController {
    private final StationFaultStatistics statistics;

    StationFaultStatisticsController(StationFaultStatistics statistics) { this.statistics = statistics; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询站点设备故障统计", description = StationFaultStatistics.BASIS)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "区间汇总、按告警类型汇总及每日明细", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<StationFaultReport>> stationFaultStatistics(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(statistics.report((Long) actor.getPrincipal(), stationId, from, to)));
    }

    @GetMapping(value = "/export", produces = XLSX)
    @Operation(summary = "导出站点设备故障统计 Excel", description = "导出故障汇总、按类型汇总及每日明细，并记录导出审计。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "设备故障统计工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportStationFaultStatistics(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] file = statistics.export((Long) actor.getPrincipal(), stationId, from, to);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("station-fault-statistics-" + stationId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(file);
    }
}
