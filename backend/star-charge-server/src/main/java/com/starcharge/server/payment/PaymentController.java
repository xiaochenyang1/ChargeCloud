package com.starcharge.server.payment;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.common.ApiResponse;

import io.swagger.v3.oas.annotations.*;
import io.swagger.v3.oas.annotations.media.*;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.security.core.Authentication;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "充电账单支付")
public class PaymentController {
    private static final Logger log = LoggerFactory.getLogger(PaymentController.class);
    private final ChargingPayments payments;
    private final PaymentLedger ledger;
    private final AlipaySandbox channel;

    PaymentController(ChargingPayments payments, PaymentLedger ledger, AlipaySandbox channel) {
        this.payments = payments;
        this.ledger = ledger;
        this.channel = channel;
    }

    @PostMapping(value = "/owners/orders/{orderNo}/payment", produces = "application/json")
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "发起支付宝沙箱付款", description = "按本人账单应付金额创建或复用支付单。待付款时返回有时效的沙箱收银台地址。")
    public ApiResponse<ChargingPayments.PaymentResult> checkout(
            @Parameter(hidden = true) Authentication actor, @PathVariable String orderNo) {
        return ApiResponse.success(payments.checkout((long) actor.getPrincipal(), orderNo));
    }

    @PostMapping(value = "/owners/orders/{orderNo}/payment/query", produces = "application/json")
    @SecurityRequirement(name = "ownerBearer")
    @Operation(summary = "核对我的支付结果", description = "待付款时向渠道查单，核验成功后入账。尚未发起返回 NOT_STARTED。")
    public ApiResponse<ChargingPayments.PaymentResult> queryPayment(
            @Parameter(hidden = true) Authentication actor, @PathVariable String orderNo) {
        return ApiResponse.success(payments.query((long) actor.getPrincipal(), orderNo));
    }

    @Schema(description = "支付宝签名表单，其他渠道字段也参与验签")
    static class AlipayNotifyForm {
        @Schema(required = true, description = "沙箱应用 ID")
        public String app_id;

        @Schema(required = true, description = "收款商户 PID")
        public String seller_id;

        @Schema(required = true, description = "商户支付单号")
        public String out_trade_no;

        @Schema(required = true, description = "支付宝交易号")
        public String trade_no;

        @Schema(required = true, description = "交易状态")
        public String trade_status;

        @Schema(required = true, description = "交易总金额（元）")
        public String total_amount;

        @Schema(required = true, example = "RSA2")
        public String sign_type;

        @Schema(required = true, description = "支付宝签名")
        public String sign;
    }

    @PostMapping(
            value = "/payments/alipay/notify",
            consumes = "application/x-www-form-urlencoded",
            produces = "text/plain")
    @Operation(
            summary = "接收支付宝异步支付通知",
            description = "接收支付宝原始表单，RSA2 验签并核对应用、商户、支付单、交易号和金额。处理或幂等重放成功返回纯文本 success。")
    public String alipayNotification(
            @io.swagger.v3.oas.annotations.parameters.RequestBody(
                            required = true,
                            content =
                                    @Content(
                                            mediaType = "application/x-www-form-urlencoded",
                                            schema =
                                                    @Schema(
                                                            implementation =
                                                                    AlipayNotifyForm.class)))
                    @RequestBody
                    MultiValueMap<String, String> fields) {
        Map<String, String> values = new HashMap<>();
        for (Map.Entry<String, List<String>> field : fields.entrySet()) {
            if (field.getValue().size() != 1) return "failure";
            values.put(field.getKey(), field.getValue().get(0));
        }
        try {
            ledger.apply(channel.notification(values));
            return "success";
        } catch (DataAccessException e) {
            log.warn("支付宝回执入账失败，将由渠道重试（{}）", e.getClass().getSimpleName());
            return "failure";
        } catch (AdminProblem e) {
            return "failure";
        }
    }
}
