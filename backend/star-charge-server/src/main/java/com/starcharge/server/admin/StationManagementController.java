package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.math.BigDecimal;
import java.util.List;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@Validated
@Tag(name="站点建档与授权")
@RestController
@RequestMapping(value="/api/v1/admin", produces="application/json")
@SecurityRequirement(name="adminBearer")
public class StationManagementController {
    private final StationManagementService service;
    public StationManagementController(StationManagementService service) { this.service = service; }

    @PostMapping("/operators/{tenantId}/stations")
    @Operation(summary="在获授权的运营商下新建站点草稿")
    public ApiResponse<AdminStation> create(@Parameter(hidden=true) Authentication user, @PathVariable @Min(1) long tenantId,
                                             @Valid @RequestBody NewStation body) {
        return ApiResponse.success(service.create((Long) user.getPrincipal(), tenantId, body));
    }

    @PutMapping("/stations/{id}")
    @Operation(summary="更新站点资料与营业状态")
    public ApiResponse<AdminStation> edit(@Parameter(hidden=true) Authentication user, @PathVariable @Min(1) long id,
                                          @Valid @RequestBody StationDetails body) {
        return ApiResponse.success(service.edit((Long) user.getPrincipal(), id, body));
    }

    @GetMapping("/stations/{id}/managers")
    @Operation(summary="查询已分配给站点的站长")
    public ApiResponse<List<String>> managers(@Parameter(hidden=true) Authentication user, @PathVariable @Min(1) long id) {
        return ApiResponse.success(service.managers((Long) user.getPrincipal(), id));
    }

    @PostMapping("/stations/{id}/managers")
    @Operation(summary="开通站长账号并分配到该站点")
    public ApiResponse<List<String>> createManager(@Parameter(hidden=true) Authentication user, @PathVariable @Min(1) long id,
                                                    @Valid @RequestBody OperatorController.Credentials body) {
        return ApiResponse.success(service.createManager((Long) user.getPrincipal(), id, body));
    }

    @PutMapping("/stations/{id}/managers/{username}")
    @Operation(summary="为已有的本运营商站长分配站点")
    public ApiResponse<List<String>> assign(@Parameter(hidden=true) Authentication user, @PathVariable @Min(1) long id,
                                            @PathVariable @Size(max=64) String username) {
        return ApiResponse.success(service.assign((Long) user.getPrincipal(), id, username, true));
    }

    @DeleteMapping("/stations/{id}/managers/{username}")
    @Operation(summary="解除该站点的站长授权")
    public ApiResponse<List<String>> revoke(@Parameter(hidden=true) Authentication user, @PathVariable @Min(1) long id,
                                            @PathVariable @Size(max=64) String username) {
        return ApiResponse.success(service.assign((Long) user.getPrincipal(), id, username, false));
    }

    public static class StationDetails {
        @NotBlank @Size(max=128) public String name;
        @NotBlank @Size(max=64) public String city;
        @NotBlank @Size(max=255) public String address;
        @Digits(integer=3,fraction=6) @DecimalMin("-180") @DecimalMax("180") public BigDecimal longitude;
        @Digits(integer=2,fraction=6) @DecimalMin("-90") @DecimalMax("90") public BigDecimal latitude;
        @Size(max=128) public String openingHours;
        @Size(max=32) public String contactPhone;
        @NotNull @Pattern(regexp="OPEN|CLOSED") public String operatingStatus;
        @JsonIgnore @AssertTrue public boolean isCoordinatePair() { return (latitude == null) == (longitude == null); }
    }

    public static class NewStation extends StationDetails {
        @NotBlank @Pattern(regexp="[A-Za-z0-9_-]{1,64}") public String stationCode;
    }
}
