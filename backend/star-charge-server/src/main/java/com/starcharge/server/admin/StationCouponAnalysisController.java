package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.StationCouponAnalysis.StationCouponReport;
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
@Tag(name = "站点优惠券使用分析")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/stations/{stationId}/coupon-analysis")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期或站点参数无效，或区间超过 31 天", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或无本站权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class StationCouponAnalysisController {
    private final StationCouponAnalysis analysis;

    StationCouponAnalysisController(StationCouponAnalysis analysis) { this.analysis = analysis; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询站点优惠券使用分析", description = StationCouponAnalysis.BASIS)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "区间汇总、按来源汇总及每日明细", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<StationCouponReport>> stationCouponAnalysis(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(analysis.report((Long) actor.getPrincipal(), stationId, from, to)));
    }

    @GetMapping(value = "/export", produces = XLSX)
    @Operation(summary = "导出站点优惠券使用分析 Excel", description = "导出渠道汇总及每日明细，并记录导出审计。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "优惠券使用分析工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportStationCouponAnalysis(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] file = analysis.export((Long) actor.getPrincipal(), stationId, from, to);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("station-coupon-analysis-" + stationId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(file);
    }
}
