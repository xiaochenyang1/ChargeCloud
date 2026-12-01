package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.StationUtilization.StationUtilizationReport;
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
@Tag(name = "站点设备利用率")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/stations/{stationId}/device-utilization")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期或站点参数无效，或查询超过 31 天", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或未获授权", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class StationUtilizationController {
    private final StationUtilization utilization;

    StationUtilizationController(StationUtilization utilization) { this.utilization = utilization; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询站点设备利用率", description = "北京时间 1–31 天，含起止日，跨日按会话时长拆分。分母是已登记枪位时长，含离线；分子是有开始时间的会话占用时长，当日截至统计快照，不等同于实际通电或在线率。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "站点汇总、每日利用率和设备明细", useReturnTypeSchema = true)
    public ApiResponse<StationUtilizationReport> stationUtilization(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(utilization.report((Long) actor.getPrincipal(), stationId, from, to));
    }

    @GetMapping("/export")
    @Operation(summary = "导出站点设备利用率 Excel", description = "与查询接口使用相同参数、授权和统计口径，导出留审计。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "站点利用率工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportStationUtilization(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] data = utilization.export((Long) actor.getPrincipal(), stationId, from, to);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("station-utilization-" + stationId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(data);
    }
}
