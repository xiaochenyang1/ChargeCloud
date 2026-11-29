package com.starcharge.server.admin;

import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.util.Map;

import javax.validation.Valid;
import javax.validation.constraints.*;

@Validated
@RestController
@Tag(name = "设备心跳")
@RequestMapping(value = "/api/v1", produces = "application/json")
public class DeviceHeartbeatController {
    private final DeviceHeartbeats service;

    DeviceHeartbeatController(DeviceHeartbeats service) {
        this.service = service;
    }

    @PostMapping("/admin/stations/{stationId}/devices/{deviceId}/heartbeat-key")
    @Operation(summary = "签发或轮换设备心跳密钥", description = "限本站运营商管理员，签发后旧密钥立即失效，设备需重新上报。")
    @SecurityRequirement(name = "adminBearer")
    public ResponseEntity<ApiResponse<DeviceKey>> rotateHeartbeatKey(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId,
            @PathVariable @Min(1) long deviceId) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(
                        ApiResponse.success(
                                new DeviceKey(
                                        service.rotate(
                                                (Long) actor.getPrincipal(),
                                                stationId,
                                                deviceId))));
    }

    @PostMapping(value = "/device-events/{deviceCode}/heartbeat", consumes = "application/json")
    @Operation(
            summary = "接收设备心跳和枪位状态",
            description =
                    "X-Device-Signature 为 Base64(HMAC-SHA256(设备密钥, 设备编号 + 换行 + 原始 JSON"
                            + " 正文))。reportedAt 为 Unix 毫秒。guns 是本次完整枪位快照。重复或乱序上报返回"
                            + " applied=false。startReceipt、stopReceipt 分别携带启动和停充指令的会话证据，响应 command"
                            + " 用于下发签名指令。",
            requestBody =
                    @io.swagger.v3.oas.annotations.parameters.RequestBody(
                            content = @Content(schema = @Schema(implementation = Heartbeat.class))))
    @SecurityRequirement(name = "deviceSignature")
    public ApiResponse<HeartbeatReceipt> acceptHeartbeat(
            @PathVariable @Pattern(regexp = "[A-Z0-9_-]{1,64}") String deviceCode,
            @Parameter(hidden = true) @RequestHeader(value = "X-Device-Signature", required = false)
                    String signature,
            @RequestBody @Size(max = 32768) String report) {
        return ApiResponse.success(service.accept(deviceCode, signature, report));
    }

    public enum GunState {
        IDLE,
        CHARGING,
        FAULT,
        UNKNOWN
    }

    public static class Heartbeat {
        @NotNull public Long reportedAt;
        @NotNull public Boolean online;
        @Valid public StartReceipt startReceipt;
        @Valid public BillReading billReading;

        @Valid public StartReceipt stopReceipt;

        @NotNull
        @Size(max = 128)
        public Map<@Pattern(regexp = "[A-Z0-9_-]{1,32}") String, @NotNull GunState> guns;
    }

    @Schema(description = "历史表底查询回执。复用原订单及会话，readingAt 须与查询一致，设备没有确证读数时 meterKwh 为空。")
    public static class BillReading {
        @NotNull public java.util.UUID commandId, orderNo, sessionId;

        @NotBlank
        @Pattern(regexp = "[A-Z0-9_-]{1,32}")
        public String gunNo;

        @NotNull @Positive public Long readingAt;

        @DecimalMin("0")
        @Digits(integer = 13, fraction = 3)
        public BigDecimal meterKwh;
    }

    public static class DeviceKey {
        public final String key;

        DeviceKey(String key) {
            this.key = key;
        }
    }

    public enum Outcome {
        RECEIVED,
        STARTED,
        REJECTED,
        ENDED,
        UNKNOWN
    }

    @Schema(description = "启停回执以各自的 commandId 关联指令，orderNo、sessionId 和 gunNo 关联原充电会话。")
    public static class StartReceipt {
        @NotNull public java.util.UUID commandId, orderNo, sessionId;

        @NotBlank
        @Pattern(regexp = "[A-Z0-9_-]{1,32}")
        public String gunNo;

        @Schema(
                description =
                        "RECEIVED 表示已收到，STARTED 表示同会话正在供电，REJECTED 表示拒绝指令（启动被拒须确认从未供电），ENDED"
                                + " 表示同会话已结束，UNKNOWN 表示待核实。")
        @NotNull
        public Outcome outcome;

        @Schema(description = "供电、明确拒绝或结束的设备事件时间，Unix 毫秒。重放时使用原值。")
        @Positive
        public Long eventAt;

        @Schema(description = "事件发生时的累计电表读数（kWh），确认开始供电时必填。")
        @DecimalMin("0")
        @Digits(integer = 13, fraction = 3)
        public BigDecimal meterKwh;

        @Size(max = 160)
        public String reason;
    }

    public static class SignedCommand {
        public final String payload, signature;

        SignedCommand(String payload, String signature) {
            this.payload = payload;
            this.signature = signature;
        }
    }

    public static class HeartbeatReceipt {
        public final boolean applied;
        public final SignedCommand command;

        HeartbeatReceipt(boolean applied, SignedCommand command) {
            this.applied = applied;
            this.command = command;
        }
    }
}
