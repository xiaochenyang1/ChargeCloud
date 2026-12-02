package com.starcharge.server.owner;

import com.starcharge.server.admin.ChargingMeters;
import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

import javax.validation.Valid;
import javax.validation.constraints.*;

@RestController
@Validated
@Tag(name = "车主充电订单")
@SecurityRequirement(name = "ownerBearer")
@RequestMapping(value = "/api/v1/owners/orders", produces = "application/json")
public class OwnerOrderController {
    private final ChargingOrders orders;

    private final ChargingMeters meters;

    OwnerOrderController(ChargingOrders orders, ChargingMeters meters) {
        this.meters = meters;
        this.orders = orders;
    }

    @PostMapping
    @Operation(summary = "扫码建单并请求启动充电", description = "传入扫码页展示的费率和本次请求的 UUID。同一车主重试同一请求返回原单。维护期间新建订单返回 409（DEVICE_MAINTENANCE）。")
    public ApiResponse<ChargingOrders.OrderView> startCharging(
            @Parameter(hidden = true) Authentication actor,
            @RequestBody @Valid StartCharging body) {
        return ApiResponse.success(orders.start((Long) actor.getPrincipal(), body));
    }

    @GetMapping
    @Operation(summary = "查询我的充电订单")
    public ApiResponse<ChargingOrders.OrderPage> listOwnerOrders(
            @Parameter(hidden = true) Authentication actor,
            @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(orders.list((Long) actor.getPrincipal(), beforeId, size));
    }

    @GetMapping("/{orderNo}")
    @Operation(summary = "查看充电订单和启停结果")
    public ApiResponse<ChargingOrders.OrderView> getOwnerOrder(
            @Parameter(hidden = true) Authentication actor, @PathVariable String orderNo) {
        return ApiResponse.success(orders.detail((Long) actor.getPrincipal(), orderNo));
    }

    @PostMapping("/{orderNo}/stop")
    @Operation(
            summary = "请求停止我的充电订单",
            description = "同一订单重复请求沿用原停充指令。设备确认结束后可查看结束时间、原因和最终表读数。",
            responses = {
                @io.swagger.v3.oas.annotations.responses.ApiResponse(
                        responseCode = "200",
                        description = "返回原订单及停充进度",
                        useReturnTypeSchema = true),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(
                        responseCode = "401",
                        description = "请先登录车主账户",
                        content =
                                @Content(
                                        schema =
                                                @Schema(
                                                        ref =
                                                                "#/components/schemas/ApiResponseVoid"))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(
                        responseCode = "404",
                        description = "订单不存在或不属于当前车主",
                        content =
                                @Content(
                                        schema =
                                                @Schema(
                                                        ref =
                                                                "#/components/schemas/ApiResponseVoid"))),
                @io.swagger.v3.oas.annotations.responses.ApiResponse(
                        responseCode = "409",
                        description = "订单当前无法发起停充",
                        content =
                                @Content(
                                        schema =
                                                @Schema(
                                                        ref =
                                                                "#/components/schemas/ApiResponseVoid")))
            })
    public ApiResponse<ChargingOrders.OrderView> stopOwnerOrder(
            @Parameter(hidden = true) Authentication actor, @PathVariable String orderNo) {
        return ApiResponse.success(orders.stop((Long) actor.getPrincipal(), orderNo));
    }

    @GetMapping("/{orderNo}/meter")
    @Operation(
            summary = "查看我的充电实时计量",
            description = "返回最近一次有效采样、电量和按订单费率快照计算的预估费用。缺少分界读数或表读数回退时金额待核对。")
    public ApiResponse<ChargingMeters.Snapshot> getOwnerMeter(
            @Parameter(hidden = true) Authentication actor, @PathVariable String orderNo) {
        return ApiResponse.success(meters.snapshot((Long) actor.getPrincipal(), orderNo));
    }

    public static class StartCharging {
        @NotBlank
        @Size(max = 36)
        public String gunToken;

        @NotNull
        @Pattern(regexp = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        public String requestId;

        @NotNull
        @Min(1)
        public Integer versionNo;

        @NotNull
        @Pattern(regexp = "PEAK|FLAT|VALLEY")
        public String band;

        @NotNull
        @DecimalMin("0")
        @Digits(integer = 4, fraction = 4)
        public BigDecimal electricityRate, serviceRate;
    }
}
