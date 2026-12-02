package com.starcharge.server.admin;

import com.starcharge.server.admin.OperatorAudit.OperationAuditPage;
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
import javax.validation.constraints.Pattern;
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
@Tag(name = "运营商操作审计")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/operators/{tenantId}/operation-audit", produces = MediaType.APPLICATION_JSON_VALUE)
public class OperatorAuditController {
    private final OperatorAudit audit;

    OperatorAuditController(OperatorAudit audit) { this.audit = audit; }

    @GetMapping
    @Operation(summary = "查询运营商操作审计", description = "仅本运营商管理员可查。日期以北京时间为准，含起止日，最多 31 天。"
            + "支持按操作者编号、站点编号、目标账号编号及操作编码筛选，按日志编号倒序分页。外部操作者身份与说明不返回。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "操作审计分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "日期区间或筛选条件无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "运营商不存在或无管理权限", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OperationAuditPage>> listOperatorAudit(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) @Min(1) Long actorId, @RequestParam(required = false) @Min(1) Long stationId,
            @RequestParam(required = false) @Min(1) Long targetAdminId,
            @RequestParam(required = false) @Pattern(regexp = "[A-Z][A-Z0-9_]{0,63}") String operation,
            @RequestParam(required = false) @Min(1) Long beforeId, @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(
                audit.list((Long) actor.getPrincipal(), tenantId, from, to, actorId, stationId, targetAdminId, operation, beforeId, size)));
    }
}
