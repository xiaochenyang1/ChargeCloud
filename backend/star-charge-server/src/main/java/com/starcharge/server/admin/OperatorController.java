package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@Tag(name="运营商管理")
@RestController
@RequestMapping(value="/api/v1/admin", produces="application/json")
@SecurityRequirement(name="adminBearer")
public class OperatorController {
    private final OperatorService service;
    public OperatorController(OperatorService service) { this.service = service; }

    @GetMapping("/me")
    @Operation(summary="查询本人平台权限和可管理的运营商")
    public ApiResponse<OperatorService.Access> me(@Parameter(hidden=true) Authentication user) {
        return ApiResponse.success(service.access((Long) user.getPrincipal()));
    }

    @PostMapping("/operators")
    @Operation(summary="开通运营商及首位管理员")
    public ApiResponse<OperatorService.Operator> onboard(@Parameter(hidden=true) Authentication user,
            @Valid @RequestBody Onboarding request) {
        return ApiResponse.success(service.onboard((Long) user.getPrincipal(), request));
    }

    public static class Credentials {
        @NotBlank @Pattern(regexp="[A-Za-z0-9_.-]{1,64}") public String username;
        @NotBlank @Size(min=8,max=72) @Schema(accessMode=Schema.AccessMode.WRITE_ONLY) public String password;
    }
    public static class Onboarding extends Credentials {
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,64}") public String tenantCode;
        @NotBlank @Size(max=128) public String name;
        @NotBlank @Size(max=255) public String reason;
    }
}
