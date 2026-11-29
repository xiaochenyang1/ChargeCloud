package com.starcharge.server.owner;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.security.OwnerTokens;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.servlet.http.HttpServletRequest;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@Tag(name = "车主账户")
@RequestMapping(value = "/api/v1/owners", produces = "application/json")
public class OwnerController {
    private final OwnerAccounts accounts;
    public OwnerController(OwnerAccounts accounts) { this.accounts = accounts; }

    @PostMapping("/codes") @Operation(summary = "发送车主手机验证码", description = "验证码按注册或登录用途区分，五分钟有效，同一用途六十秒后可重发。")
    public ApiResponse<Void> sendOwnerCode(@Valid @RequestBody SendCode body, HttpServletRequest req) {
        accounts.sendCode(body.phone, body.purpose, req.getRemoteAddr());
        return ApiResponse.success(null);
    }
    @PostMapping("/registration") @Operation(summary = "使用手机号注册车主账号")
    public ApiResponse<OwnerSession> registerOwner(@Valid @RequestBody Registration body) {
        return ApiResponse.success(new OwnerSession(accounts.register(body.phone, body.password, body.code)));
    }
    @PostMapping("/login/password") @Operation(summary = "使用密码登录车主账号")
    public ApiResponse<OwnerSession> loginOwnerByPassword(@Valid @RequestBody PasswordLogin body) {
        return ApiResponse.success(new OwnerSession(accounts.passwordLogin(body.phone, body.password)));
    }
    @PostMapping("/login/code") @Operation(summary = "使用手机验证码登录车主账号")
    public ApiResponse<OwnerSession> loginOwnerByCode(@Valid @RequestBody CodeLogin body) {
        return ApiResponse.success(new OwnerSession(accounts.codeLogin(body.phone, body.code)));
    }
    @GetMapping("/me") @Operation(summary = "查看我的车主账户") @SecurityRequirement(name = "ownerBearer")
    public ApiResponse<OwnerAccounts.OwnerInfo> currentOwner(@Parameter(hidden = true) Authentication auth) {
        return ApiResponse.success(accounts.me((Long) auth.getPrincipal()));
    }

    public enum Purpose { REGISTER, LOGIN }
    public static class PhoneInput { @NotNull @Pattern(regexp = "1[3-9][0-9]{9}") public String phone; }
    public static class SendCode extends PhoneInput { @NotNull public Purpose purpose; }
    public static class CodeLogin extends PhoneInput { @NotNull @Pattern(regexp = "[0-9]{6}") public String code; }
    public static class Registration extends CodeLogin {
        @NotBlank @Size(min = 8, max = 72) @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) public String password;
    }
    public static class PasswordLogin extends PhoneInput {
        @NotBlank @Size(max = 72) @Schema(format = "password", accessMode = Schema.AccessMode.WRITE_ONLY) public String password;
    }
    public static class OwnerSession {
        public final String accessToken, tokenType = "Bearer";
        public final int expiresIn = OwnerTokens.LIFETIME_SECONDS;
        OwnerSession(String token) { accessToken = token; }
    }
}
