package com.starcharge.server.owner;

import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.owner.OwnerMessages.MessageKind;
import com.starcharge.server.owner.OwnerMessages.OwnerMessagePage;
import com.starcharge.server.owner.OwnerMessages.OwnerMessageRead;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import javax.validation.constraints.Max;
import javax.validation.constraints.Min;
import javax.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

@RestController
@Validated
@Tag(name = "车主消息中心")
@SecurityRequirement(name = "ownerBearer")
@RequestMapping(value = "/api/v1/owners/messages", produces = "application/json")
public class OwnerMessageController {
    private final OwnerMessages messages;

    OwnerMessageController(OwnerMessages messages) {
        this.messages = messages;
    }

    @GetMapping
    @Operation(summary = "查询我的站内消息",
            description = "只查本人的已确认充电启停及已入账充电付款、退款。使用已有记录，按业务时间倒序；同毫秒按类型和记录编号续页。列表不自动标记已读。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "消息分页与全部未读数", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效车主令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OwnerMessagePage>> listOwnerMessages(
            @Parameter(hidden = true) Authentication actor,
            @Parameter(description = "上一页返回的 nextCursor，首次不传") @RequestParam(required = false) @Size(min = 1, max = 64) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(messages.list((Long) actor.getPrincipal(), cursor, size)));
    }

    @PutMapping("/{kind}/{sourceId}/read")
    @Operation(summary = "标记我的单条消息已读", description = "使用列表返回的类型与记录编号，无请求体。重复提交返回首次已读时间，不影响其他消息。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "首次已读时间", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效车主令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "消息不存在或不属于本人",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OwnerMessageRead>> markOwnerMessageRead(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable MessageKind kind, @PathVariable @Min(1) long sourceId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(messages.markRead((Long) actor.getPrincipal(), kind, sourceId)));
    }
}
