package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.StationTariffAnalysis.StationTariffReport;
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
@Tag(name = "站点峰谷时段分析")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/stations/{stationId}/tariff-analysis")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期或站点参数无效，或区间超过 31 天", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或未获授权", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class StationTariffAnalysisController {
    private final StationTariffAnalysis analysis;

    StationTariffAnalysisController(StationTariffAnalysis analysis) { this.analysis = analysis; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询站点峰谷时段分析", description = "按北京时间会话结束日筛选已出账分段（含起止日，最多 31 天），沿用历史账单峰、平、谷及分段金额；跨日不按自然日估算拆分。分段原金额不等于实收。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "区间汇总、分时段汇总和每日时段明细", useReturnTypeSchema = true)
    public ApiResponse<StationTariffReport> stationTariffAnalysis(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(analysis.report((Long) actor.getPrincipal(), stationId, from, to));
    }

    @GetMapping("/export")
    @Operation(summary = "导出站点峰谷时段分析 Excel", description = "使用与查询相同的授权、日期和口径，导出时段汇总和每日时段明细并留审计。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "峰谷时段分析工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportStationTariffAnalysis(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] file = analysis.export((Long) actor.getPrincipal(), stationId, from, to);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("station-tariff-analysis-" + stationId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(file);
    }
}
