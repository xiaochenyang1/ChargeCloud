package com.starcharge.server.admin;

import com.starcharge.server.admin.OperatorAccounts.OperatorAccount;
import com.starcharge.server.admin.OperatorAccounts.OperatorAccountPage;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@Tag(name = "后台管理员管理")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/operators/{tenantId}/admin-accounts", produces = MediaType.APPLICATION_JSON_VALUE)
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "请求参数无效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "未登录或登录失效", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "目标不存在或不在可管理权限范围内", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class OperatorAccountController {
    private final OperatorAccounts accounts;

    OperatorAccountController(OperatorAccounts accounts) { this.accounts = accounts; }

    @GetMapping
    @Operation(summary = "列出运营商后台账号", description = "仅本运营商管理员可查。按账号编号倒序分页，不返回凭据。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "账号分页", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<OperatorAccountPage>> listOperatorAccounts(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "50") @Min(1) @Max(100) int size) {
        return result(accounts.list((Long) actor.getPrincipal(), tenantId, beforeId, size));
    }

    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "新增站长账号", description = "新账号角色固定为站长；创建、初始站点授权和审计同事务提交。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "已新增的站长账号", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "账号名已存在", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OperatorAccount>> createStationAccount(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId, @Valid @RequestBody CreateStationAccount body) {
        return result(accounts.create((Long) actor.getPrincipal(), tenantId, body));
    }

    @PutMapping(value = "/{adminId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "编辑站长登录名", description = "只修改登录名，不改变角色和站点授权。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "更新后的账号", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "账号名已存在", content = @Content(mediaType = "application/json", schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OperatorAccount>> renameStationAccount(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId, @PathVariable @Min(1) long adminId, @Valid @RequestBody RenameStationAccount body) {
        return result(accounts.rename((Long) actor.getPrincipal(), tenantId, adminId, body));
    }

    @PutMapping(value = "/{adminId}/status", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "启用或停用站长账号", description = "停用后已有登录令牌失效，重新启用不恢复旧令牌；不取消原站点授权。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "更新后的账号", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<OperatorAccount>> setStationAccountStatus(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId, @PathVariable @Min(1) long adminId, @Valid @RequestBody SetStationAccountStatus body) {
        return result(accounts.enable((Long) actor.getPrincipal(), tenantId, adminId, body));
    }

    @PutMapping(value = "/{adminId}/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "重置站长密码", description = "更新密码并清除登录失败次数和临时锁定，使旧令牌失效，不改变启停状态。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "账号概况，不返回密码", useReturnTypeSchema = true)
    public ResponseEntity<ApiResponse<OperatorAccount>> resetStationAccountPassword(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId, @PathVariable @Min(1) long adminId, @Valid @RequestBody ResetStationAccountPassword body) {
        return result(accounts.reset((Long) actor.getPrincipal(), tenantId, adminId, body));
    }

    private static <T> ResponseEntity<ApiResponse<T>> result(T response) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(response));
    }

    public static class AccountChange {
        @NotBlank @Size(max = 100)
        @Schema(description = "操作原因，不要填写密码或其他敏感信息")
        public String reason;
    }

    public static class RenameStationAccount extends AccountChange {
        @NotNull @Pattern(regexp = "[A-Za-z0-9_.-]{1,64}")
        public String username;
    }

    public static class CreateStationAccount extends RenameStationAccount {
        @NotNull @Min(1)
        public Long stationId;
        @NotBlank @Size(min = 8, max = 72)
        @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY, description = "至少 8 个字符，UTF-8 长度最多 72 字节")
        public String password;
    }

    public static class SetStationAccountStatus extends AccountChange {
        @NotNull public Boolean enabled;
    }

    public static class ResetStationAccountPassword extends AccountChange {
        @NotBlank @Size(min = 8, max = 72)
        @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY, description = "至少 8 个字符，UTF-8 长度最多 72 字节")
        public String password;
    }
}
