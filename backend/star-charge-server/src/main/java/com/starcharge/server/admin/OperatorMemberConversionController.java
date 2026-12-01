package com.starcharge.server.admin;

import static com.starcharge.server.admin.FinancialReportController.XLSX;

import com.starcharge.server.admin.OperatorMemberConversion.OperatorMemberConversionReport;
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
@Tag(name = "运营商会员转化分析")
@SecurityRequirement(name = "adminBearer")
@RequestMapping("/api/v1/admin/operators/{tenantId}/member-conversion")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期或运营商参数无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "运营商不存在或未获运营商管理员授权", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class OperatorMemberConversionController {
    private final OperatorMemberConversion conversion;

    OperatorMemberConversionController(OperatorMemberConversion conversion) { this.conversion = conversion; }

    @GetMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "查询运营商会员转化分析", description = OperatorMemberConversion.BASIS)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "会员转化区间汇总和每日明细", useReturnTypeSchema = true)
    public ApiResponse<OperatorMemberConversionReport> operatorMemberConversion(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ApiResponse.success(conversion.report((Long) actor.getPrincipal(), tenantId, from, to));
    }

    @GetMapping("/export")
    @Operation(summary = "导出运营商会员转化分析 Excel", description = "使用相同权限、日期和统计口径，导出区间汇总及每日明细并留审计。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "会员转化分析工作簿", content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    public ResponseEntity<byte[]> exportOperatorMemberConversion(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        byte[] data = conversion.export((Long) actor.getPrincipal(), tenantId, from, to);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("operator-member-conversion-" + tenantId + "-" + from + "-" + to + ".xlsx").build().toString())
                .body(data);
    }
}
