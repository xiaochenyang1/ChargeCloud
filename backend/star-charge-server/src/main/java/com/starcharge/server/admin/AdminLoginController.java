package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.security.AdminTokens;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.NotBlank;
import javax.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "后台登录")
public class AdminLoginController {
    private final AdminLoginService logins;

    public AdminLoginController(AdminLoginService logins) {
        this.logins = logins;
    }

    @PostMapping(value = "/api/v1/admin/login", consumes = "application/json", produces = "application/json")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "登录成功", useReturnTypeSchema = true)
    @Operation(operationId = "loginAdmin", summary = "管理员登录",
            description = "返回一小时有效的 Bearer JWT。连续五次密码错误锁定十五分钟。",
            responses = @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401",
                    description = "账号或密码无效，包括账号停用或暂时锁定",
                    content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid"))))
    public ResponseEntity<ApiResponse<LoginToken>> login(@Valid @RequestBody LoginRequest request) {
        String token = logins.login(request.username, request.password);
        if (token == null) {
            return ResponseEntity.status(401).body(ApiResponse.error("LOGIN_FAILED", "账号或密码无效"));
        }
        return ResponseEntity.ok(ApiResponse.success(new LoginToken(token)));
    }

    public static class LoginRequest {
        @NotBlank @Size(max = 64)
        @Schema(example = "demo_admin_a")
        public String username;

        @NotBlank @Size(max = 72)
        @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY)
        public String password;
    }

    public static class LoginToken {
        public final String accessToken;
        public final String tokenType = "Bearer";
        public final int expiresIn = AdminTokens.LIFETIME_SECONDS;

        LoginToken(String accessToken) {
            this.accessToken = accessToken;
        }
    }
}
