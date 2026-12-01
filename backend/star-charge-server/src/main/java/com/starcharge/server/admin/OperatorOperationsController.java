package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.OperatorOperations.OperatorOperationsReport;
import com.starcharge.server.admin.OperatorOperations.RankingMetric;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import javax.validation.constraints.Max;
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
@Tag(name = "运营商运营统计")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/operators/{tenantId}/operations")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期、排行指标或条数无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "运营商不存在或未获运营商管理员授权", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class OperatorOperationsController {
    private final OperatorOperations operations;

    OperatorOperationsController(OperatorOperations operations) { this.operations = operations; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询运营商多站汇总与站点排行", description = "仅本运营商管理员。沿用单站运营统计口径。汇总含所有站点；榜单按指定指标降序，同值按站点编号升序。日期为北京时间，含起止日，最多 31 天。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "全部站点汇总与前 N 站排行", useReturnTypeSchema = true)
    public ApiResponse<OperatorOperationsReport> operatorOperations(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NET_AMOUNT") RankingMetric metric, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return ApiResponse.success(operations.report((Long) actor.getPrincipal(), tenantId, from, to, metric, limit));
    }

    @GetMapping("/export")
    @Operation(summary = "导出运营商运营汇总和站点排行 Excel", description = "与查询使用相同权限、统计口径、排行指标和条数。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "运营汇总和站点排行工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportOperatorOperations(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "NET_AMOUNT") RankingMetric metric, @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        byte[] body = operations.export((Long) actor.getPrincipal(), tenantId, from, to, metric, limit);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("operator-operations-" + tenantId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(body);
    }
}
