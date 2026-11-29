package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.OptBoolean;
import com.starcharge.server.common.ApiResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import javax.validation.Valid;
import javax.validation.constraints.*;
import org.springframework.security.core.Authentication;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;

@Validated
@RestController
@Tag(name = "站点计费")
@SecurityRequirement(name = "adminBearer")
@RequestMapping(value = "/api/v1/admin/stations/{stationId}/price-rules", produces = "application/json")
public class PriceRuleController {
    private final StationPricing pricing;

    public PriceRuleController(StationPricing pricing) { this.pricing = pricing; }

    @InitBinder("priceDraft")
    void bindDraftFields(WebDataBinder binder) { binder.initDirectFieldAccess(); }

    @GetMapping
    @Operation(summary = "查询计费草稿与历史版本", description = "按创建顺序从新到旧，运营商管理员和获配站长可查看。")
    public ApiResponse<StationPricing.PricePage> listPriceRules(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @RequestParam(required = false) @Min(1) Long beforeId,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return ApiResponse.success(pricing.list((Long) user.getPrincipal(), stationId, beforeId, size));
    }

    @GetMapping("/{ruleId}")
    @Operation(summary = "查看版本和分时费率")
    public ApiResponse<StationPricing.PriceDetail> getPriceRule(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long ruleId) {
        return ApiResponse.success(pricing.detail((Long) user.getPrincipal(), stationId, ruleId));
    }

    @PostMapping
    @Operation(summary = "新建计费草稿")
    public ApiResponse<StationPricing.PriceVersion> createPriceRule(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @RequestBody @Valid PriceDraft body) {
        return ApiResponse.success(pricing.create((Long) user.getPrincipal(), stationId, body));
    }

    @PutMapping("/{ruleId}")
    @Operation(summary = "编辑计费草稿", description = "传入读取草稿时的 revision 和全部时段。草稿已变更或发布时返回 409。")
    public ApiResponse<StationPricing.PriceVersion> editPriceRule(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long ruleId,
            @RequestParam @Min(1) int revision, @RequestBody @Valid PriceDraft body) {
        return ApiResponse.success(pricing.edit((Long) user.getPrincipal(), stationId, ruleId, revision, body));
    }

    @DeleteMapping("/{ruleId}")
    @Operation(summary = "删除计费草稿")
    public ApiResponse<Void> deletePriceRule(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long ruleId, @RequestParam @Min(1) int revision) {
        pricing.delete((Long) user.getPrincipal(), stationId, ruleId, revision);
        return ApiResponse.success(null);
    }

    @PostMapping("/{ruleId}/publication")
    @Operation(summary = "发布站点计费版本", description = "生效时间留空表示立即启用，也可指定北京时间。同一站点每个生效时刻仅对应一个版本。")
    public ApiResponse<StationPricing.PriceVersion> publishPriceRule(@Parameter(hidden = true) Authentication user,
            @PathVariable @Min(1) long stationId, @PathVariable @Min(1) long ruleId,
            @RequestParam @Min(1) int revision, @RequestBody @Valid PricePublication body) {
        return ApiResponse.success(pricing.publish((Long) user.getPrincipal(), stationId, ruleId, revision, body.effectiveAt));
    }

    public static class PriceDraft {
        @NotBlank @Size(max = 80) public String name;
        @NotNull @Size(min = 1, max = 512) public List<@NotNull @Valid PricePeriod> periods;
    }

    public static class PricePublication {
        @Schema(implementation = String.class, nullable = true, description = "北京时间，格式为 yyyy-MM-ddTHH:mm:ss；留空立即生效", example = "2027-01-01T00:00:00")
        @JsonFormat(pattern = "uuuu-MM-dd'T'HH:mm:ss", lenient = OptBoolean.FALSE)
        public LocalDateTime effectiveAt;
    }

    public static class PricePeriod {
        @Schema(description = "常规日留空，节假日填具体日期")
        @JsonFormat(pattern = "uuuu-MM-dd", lenient = OptBoolean.FALSE)
        public LocalDate specialDate;
        @Schema(description = "北京时间，从此分钟开始执行，直到下一时段或当日结束", example = "00:00")
        @NotNull @Pattern(regexp = "(?:[01][0-9]|2[0-3]):[0-5][0-9]") public String startTime;
        @Schema(description = "峰、平、谷", allowableValues = {"PEAK", "FLAT", "VALLEY"})
        @NotNull @Pattern(regexp = "PEAK|FLAT|VALLEY") public String band;
        @Schema(description = "电费单价，元/kWh")
        @NotNull @DecimalMin("0") @Digits(integer = 4, fraction = 4) public BigDecimal electricityRate;
        @Schema(description = "服务费单价，元/kWh")
        @NotNull @DecimalMin("0") @Digits(integer = 4, fraction = 4) public BigDecimal serviceRate;
    }
}
