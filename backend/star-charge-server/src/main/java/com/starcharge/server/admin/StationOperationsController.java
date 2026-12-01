package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.StationOperations.StationOperationsReport;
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
@Tag(name = "站点运营统计")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/stations/{stationId}/operations")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期或站点参数无效，或查询超过 31 天", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点不存在或未获授权", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class StationOperationsController {
    private final StationOperations operations;

    StationOperationsController(StationOperations operations) { this.operations = operations; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询站点运营统计", description = "北京时间，含起止日，最多 31 天。订单按创建日，已出账电量按会话结束日，实收和成功退款按本地入账日，告警按发生日。空白日补零。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "区间汇总和每日明细", useReturnTypeSchema = true)
    public ApiResponse<StationOperationsReport> stationOperations(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(operations.report((Long) actor.getPrincipal(), stationId, from, to));
    }

    @GetMapping("/export")
    @Operation(summary = "导出站点运营统计 Excel", description = "与查询接口同口径和授权范围，包含运营汇总和每日明细。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "运营统计工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportStationOperations(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] body = operations.export((Long) actor.getPrincipal(), stationId, from, to);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("station-operations-" + stationId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(body);
    }
}
