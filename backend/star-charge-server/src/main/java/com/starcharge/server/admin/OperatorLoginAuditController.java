package com.starcharge.server.admin;

import com.starcharge.server.admin.OperatorLoginAudit.LoginAuditPage;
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
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@Tag(name = "运营商登录审计")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/operators/{tenantId}/login-audit", produces = MediaType.APPLICATION_JSON_VALUE)
public class OperatorLoginAuditController {
    private final OperatorLoginAudit audit;

    OperatorLoginAuditController(OperatorLoginAudit audit) { this.audit = audit; }

    @GetMapping
    @Operation(summary = "查询运营商登录审计", description = "仅本运营商管理员可查。只返回事件发生时唯一归属于本租户的非平台账号的登录结果，不回填历史日志。"
            + "日期按北京时间计算，含起止日最多 31 天；可按账号编号和登录结果筛选，按日志编号倒序分页。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "登录审计分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "筛选条件无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "运营商不存在或无管理权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<LoginAuditPage>> listOperatorLoginAudit(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Min(1) Long adminId, @RequestParam(required = false) Boolean success,
            @RequestParam(required = false) @Min(1) Long beforeId, @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(
                audit.list((Long) actor.getPrincipal(), tenantId, from, to, adminId, success, beforeId, size)));
    }
}
