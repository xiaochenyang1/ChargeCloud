package com.starcharge.server.admin;

import com.starcharge.server.admin.StationFaultTickets.*;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.Valid;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "站点故障工单")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/fault-tickets", produces = "application/json")
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "操作成功", useReturnTypeSchema = true)
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "参数无效", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
@io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "站点或相关资源不存在，或未获授权", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
public class StationFaultTicketController {
    private final StationFaultTickets tickets;

    StationFaultTicketController(StationFaultTickets tickets) {
        this.tickets = tickets;
    }

    @GetMapping
    @Operation(summary = "分页查看本站故障工单", description = "所属运营商管理员或本站站长可按状态筛选，使用 nextBeforeId 续页。")
    public ApiResponse<FaultTicketPage> listFaultTickets(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size, @RequestParam(required = false) State state) {
        return ApiResponse.success(tickets.list((Long) actor.getPrincipal(), stationId, beforeId, size, state));
    }

    @PostMapping
    @Operation(summary = "从本站告警创建故障工单", description = "一条告警最多关联一张工单，重复建单返回原工单，不改写原说明或告警。")
    public ApiResponse<FaultTicketDetail> createFaultTicket(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @Valid @RequestBody NewFaultTicket request) {
        return ApiResponse.success(tickets.create((Long) actor.getPrincipal(), stationId, request));
    }

    @GetMapping("/{ticketId}")
    @Operation(summary = "查看工单详情及流转记录", description = "返回当前账号可执行的动作、可分派的本站处理人和按版本排序的操作记录。")
    public ApiResponse<FaultTicketDetail> detailFaultTicket(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long ticketId) {
        return ApiResponse.success(tickets.detail((Long) actor.getPrincipal(), stationId, ticketId));
    }

    @PostMapping("/{ticketId}/actions")
    @Operation(summary = "分派、提交、退回或验收工单", description = "ASSIGN 指定本站处理人；仅当前处理人可 SUBMIT。本站管理账号可 ACCEPT 或 RETURN。每次必填说明与当前版本；不改变告警、设备或充电订单状态。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "403", description = "仅当前处理人可提交验收", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "409", description = "工单版本已变化或动作不适用", content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<FaultTicketDetail> actOnFaultTicket(@Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long ticketId,
            @Valid @RequestBody FaultTicketAction request) {
        return ApiResponse.success(tickets.act((Long) actor.getPrincipal(), stationId, ticketId, request));
    }
}
