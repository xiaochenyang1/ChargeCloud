package com.starcharge.server.admin;

import com.starcharge.server.admin.ChargingCoupons.Page;
import com.starcharge.server.admin.OperatorMemberActivity.MemberActivityPage;
import com.starcharge.server.admin.OperatorMembers.OperatorMemberProfile;
import com.starcharge.server.common.ApiResponse;
import com.starcharge.server.owner.OwnerPoints.PointPage;
import com.starcharge.server.owner.OwnerWallet.MemberSpending;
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
@Tag(name = "运营商会员名单")
@SecurityRequirement(name = "adminBearer")
public class OperatorMemberController {
    private final OperatorMembers members;

    OperatorMemberController(OperatorMembers members) {
        this.members = members;
    }

    @GetMapping(value = "/api/v1/admin/operators/{tenantId}/members/{ownerId}", produces = "application/json")
    @Operation(summary = "查看本运营商车主详情",
            description = "仅本运营商管理员可读，且车主须在本运营商名单中。只显示脱敏手机号、成长等级、本运营商累计消费与成功退款，以及按订单 ID 倒序分页的本运营商充电记录。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "车主摘要、累计消费及充电订单分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "编号或分页参数无效",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "未获运营商管理授权或车主不在本运营商名单中",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<OperatorMemberProfile>> getOperatorMemberProfile(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long tenantId,
            @PathVariable @Min(1) long ownerId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(members.profile((Long) actor.getPrincipal(), tenantId, ownerId, beforeId, size)));
    }

    @GetMapping(value = "/api/v1/admin/operators/{tenantId}/members/{ownerId}/coupons", produces = "application/json")
    @Operation(summary = "查询本运营商车主优惠券",
            description = "仅启用运营商的管理员可读，车主须在本运营商名单中。按券 ID 倒序查询本站点发出的全部状态优惠券；续页将 nextBeforeId 原样传入 beforeId。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "本运营商站点券分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "编号或分页参数无效",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "未获运营商管理授权或车主不在名单中",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<Page>> listOperatorMemberCoupons(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long tenantId,
            @PathVariable @Min(1) long ownerId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(members.coupons((Long) actor.getPrincipal(), tenantId, ownerId, beforeId, size)));
    }

    @GetMapping(value = "/api/v1/admin/operators/{tenantId}/members/{ownerId}/points", produces = "application/json")
    @Operation(summary = "查询本运营商车主积分与明细",
            description = "仅启用运营商的管理员可读，车主须在本运营商名单中。余额与明细均限本运营商；无流水时 accounts 为空，有过流水但扣至零时返回零余额。按流水 ID 倒序，续页将 nextBeforeId 原样传入 beforeId。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "本运营商积分账户和积分明细分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "编号或分页参数无效",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "未获运营商管理授权或车主不在名单中",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<PointPage>> listOperatorMemberPoints(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long tenantId,
            @PathVariable @Min(1) long ownerId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(members.points((Long) actor.getPrincipal(), tenantId, ownerId, beforeId, size)));
    }

    @GetMapping(value = "/api/v1/admin/operators/{tenantId}/members/{ownerId}/activity", produces = "application/json")
    @Operation(summary = "查询本运营商车主业务动态",
            description = "仅启用运营商的管理员可查询名单内车主。合并已有充电下单和启停时间、已入账支付及退款、已付款会员购买和站点券发放或领取记录。按业务时间倒序，时间相同以类型和记录编号续页；不采集额外行为或返回渠道交易号。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "200", description = "本运营商业务动态分页", useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "400", description = "编号或分页参数无效",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "401", description = "需要有效后台令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(responseCode = "404", description = "未获运营商管理授权或车主不在名单中",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ResponseEntity<ApiResponse<MemberActivityPage>> listOperatorMemberActivity(
            @Parameter(hidden = true) Authentication actor, @PathVariable @Min(1) long tenantId,
            @PathVariable @Min(1) long ownerId,
            @Parameter(description = "上一页返回的 nextCursor，首次不传") @RequestParam(required = false) @Size(min = 1, max = 64) String cursor,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(members.activity((Long) actor.getPrincipal(), tenantId, ownerId, cursor, size)));
    }

    @GetMapping(
            value = "/api/v1/admin/operators/{tenantId}/members/{ownerId}/spending",
            produces = "application/json")
    @Operation(
            summary = "查看本运营商一位名单车主的累计消费",
            description = "仅本运营商管理员可读。按已入账充电实付、已付款会员购买和成功退款分别统计金额和笔数。优惠单列，不重复扣减；未付订单不计实付。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "本运营商范围的累计金额与笔数，无消费时为零",
            useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "需要有效后台令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "404",
            description = "未获启用运营商的管理授权，或车主不在本运营商名单中",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<MemberSpending> getOperatorMemberSpending(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @PathVariable @Min(1) long ownerId) {
        return ApiResponse.success(
                members.spending((Long) actor.getPrincipal(), tenantId, ownerId));
    }

    @GetMapping(value = "/api/v1/admin/operators/{tenantId}/members", produces = "application/json")
    @Operation(
            summary = "分页查询本运营商会员名单并按成长等级筛选",
            description = "仅本运营商管理员可读。已建充电单、会员购买单或持有本站点券的车主按 ID 升序去重，不等同付费会员。余额为整数字符串，手机号已脱敏。")
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "200",
            description = "同一版本的等级说明及匹配车主",
            useReturnTypeSchema = true)
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "401",
            description = "需要有效后台令牌",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "404",
            description = "运营商不存在、已停用或未获运营商管理授权",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    @io.swagger.v3.oas.annotations.responses.ApiResponse(
            responseCode = "409",
            description = "等级说明版本已变，请从第一页重新筛选",
            content = @Content(schema = @Schema(ref = "#/components/schemas/ApiResponseVoid")))
    public ApiResponse<OperatorMembers.MemberDirectoryPage> listOperatorMembers(
            @Parameter(hidden = true) Authentication actor,
            @PathVariable @Min(1) long tenantId,
            @Parameter(description = "等级序号；省略返回全部，0 为未判级")
                    @RequestParam(required = false)
                    @Min(0)
                    @Max(20)
                    Integer rank,
            @Parameter(description = "预期说明版本，用于筛选或续页；变更时返回 409")
                    @RequestParam(required = false)
                    @Min(0)
                    Integer revision,
            @RequestParam(defaultValue = "0") @Min(0) long afterId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(
                members.list((Long) actor.getPrincipal(), tenantId, rank, revision, afterId, size));
    }
}
