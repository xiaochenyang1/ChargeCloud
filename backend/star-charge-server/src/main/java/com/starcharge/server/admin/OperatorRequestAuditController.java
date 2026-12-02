package com.starcharge.server.admin;

import com.starcharge.server.admin.OperatorRequestAudit.Method;
import com.starcharge.server.admin.OperatorRequestAudit.RequestAuditPage;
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
@Tag(name = "运营商接口访问与异常日志")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/operators/{tenantId}/request-audit", produces = MediaType.APPLICATION_JSON_VALUE)
public class OperatorRequestAuditController {
    private final OperatorRequestAudit audit;

    OperatorRequestAuditController(OperatorRequestAudit audit) { this.audit = audit; }

    @GetMapping
    @Operation(summary = "查询运营商接口访问与异常日志", description = "仅本运营商管理员可查已确认归属的后台访问日志。按北京时间查询，"
            + "含起止日最多 31 天，只返回最近 30 天记录。支持按请求方法、状态码及是否为服务端异常筛选，按日志编号倒序分页。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "接口访问日志分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "筛选条件无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "运营商不存在或无管理权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<RequestAuditPage>> listOperatorRequestAudit(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) Method method, @RequestParam(required = false) @Min(100) @Max(599) Integer status,
            @RequestParam(defaultValue = "false") boolean errorsOnly, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(
                audit.list((Long) actor.getPrincipal(), tenantId, from, to, method, status, errorsOnly, beforeId, size)));
    }
}
