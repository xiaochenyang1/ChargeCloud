package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.UUID;

import javax.validation.constraints.*;

@Validated
@RestController
@Tag(name = "设备计量")
public class DeviceMeterController {
    private final ChargingMeters meters;

    DeviceMeterController(ChargingMeters meters) {
        this.meters = meters;
    }

    @PostMapping(
            value = "/api/v1/device-events/{deviceCode}/meter",
            consumes = "application/json",
            produces = "application/json")
    @Operation(
            summary = "接收设备充电计量采样",
            description =
                    "按设备、枪号、订单和会话核对。签名为 Base64(HMAC-SHA256(设备密钥, meter + 换行 + 设备编号 + 换行 +"
                        + " 原始正文))。相同采样时间只入库一次。",
            requestBody =
                    @io.swagger.v3.oas.annotations.parameters.RequestBody(
                            content = @Content(schema = @Schema(implementation = Sample.class))))
    @SecurityRequirement(name = "deviceSignature")
    public ApiResponse<Result> acceptMeterSample(
            @PathVariable @Pattern(regexp = "[A-Z0-9_-]{1,64}") String deviceCode,
            @Parameter(hidden = true) @RequestHeader(value = "X-Device-Signature", required = false)
                    String signature,
            @RequestBody @Size(max = 4096) String report) {
        return ApiResponse.success(new Result(meters.accept(deviceCode, signature, report)));
    }

    public static class Sample {
        @NotNull public UUID orderNo, sessionId;

        @NotNull
        @Pattern(regexp = "[A-Z0-9_-]{1,32}")
        public String gunNo;

        @NotNull
        @Positive
        @Schema(description = "设备采样时间，Unix 毫秒")
        public Long sampledAt;

        @NotNull
        @DecimalMin("0")
        @Digits(integer = 13, fraction = 3)
        @Schema(description = "累计电表读数（kWh）")
        public BigDecimal meterKwh;

        @NotNull
        @DecimalMin("0")
        @Digits(integer = 6, fraction = 3)
        public BigDecimal powerKw, voltageV, currentA;
    }

    public enum Disposition {
        ACCEPTED,
        DUPLICATE,
        CONFLICT,
        OUT_OF_ORDER,
        INVALID_TIME,
        INACTIVE_SESSION,
        METER_ROLLBACK
    }

    public static class Result {
        public final Disposition disposition;

        Result(Disposition d) {
            disposition = d;
        }
    }
}
