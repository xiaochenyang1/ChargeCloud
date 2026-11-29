package com.starcharge.server.payment;

import com.alipay.api.*;
import com.alipay.api.domain.*;
import com.alipay.api.internal.util.AlipaySignature;
import com.alipay.api.request.*;
import com.alipay.api.response.*;
import com.starcharge.server.admin.AdminProblem;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Component
class AlipaySandbox {
    private static final Logger log = LoggerFactory.getLogger(AlipaySandbox.class);
    static final String GATEWAY = "https://openapi-sandbox.dl.alipaydev.com/gateway.do";
    private static final DateTimeFormatter EXPIRY =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"));
    final String appId, sellerId;
    private final String publicKey, notifyUrl, h5Url;
    private final AlipayClient client;

    AlipaySandbox(
            @Value("${ALIPAY_APP_ID:}") String appId,
            @Value("${ALIPAY_SELLER_ID:}") String sellerId,
            @Value("${ALIPAY_PRIVATE_KEY:}") String privateKey,
            @Value("${ALIPAY_PUBLIC_KEY:}") String publicKey,
            @Value("${ALIPAY_NOTIFY_URL:}") String notifyUrl,
            @Value("${ALIPAY_H5_URL:}") String h5Url) {
        this.appId = appId.trim();
        this.sellerId = sellerId.trim();
        this.publicKey = publicKey.trim();
        this.notifyUrl = notifyUrl.trim();
        this.h5Url = h5Url.trim();
        AlipayClient configured = null;
        if (this.appId.matches("[0-9]{1,32}")
                && this.sellerId.matches("[0-9]{1,32}")
                && !privateKey.trim().isEmpty()
                && !this.publicKey.isEmpty()
                && validUrl(this.notifyUrl)
                && validUrl(this.h5Url)) {
            AlipayConfig config = new AlipayConfig();
            config.setServerUrl(GATEWAY);
            config.setAppId(this.appId);
            config.setPrivateKey(privateKey.trim());
            config.setAlipayPublicKey(this.publicKey);
            config.setCharset("UTF-8");
            config.setFormat("json");
            config.setSignType("RSA2");
            config.setConnectTimeout(3000);
            config.setReadTimeout(5000);
            try {
                configured = new DefaultAlipayClient(config);
            } catch (AlipayApiException invalidConfig) {
                log.warn("支付宝沙箱 SDK 初始化失败，请检查沙箱收款配置");
            }
        }
        client = configured;
    }

    private static boolean validUrl(String value) {
        try {
            URI url = URI.create(value);
            return ("https".equals(url.getScheme()) || "http".equals(url.getScheme()))
                    && url.getHost() != null
                    && url.getRawUserInfo() == null
                    && url.getRawQuery() == null
                    && url.getRawFragment() == null;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    boolean configured() {
        return client != null;
    }

    void requireConfigured() {
        if (!configured())
            throw new AdminProblem(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ALIPAY_NOT_CONFIGURED",
                    "支付宝沙箱收款配置尚未就绪，请联系运营人员");
    }

    void merchant(PaymentLedger.Attempt p) {
        merchant(p.appId, p.sellerId);
    }

    void merchant(String expectedApp, String expectedSeller) {
        requireConfigured();
        if (!appId.equals(expectedApp) || !sellerId.equals(expectedSeller)) throw unavailable();
    }

    String checkout(PaymentLedger.Attempt p) {
        merchant(p);
        return checkout(p.paymentNo, p.amount, p.expiresAt, "充电账单", "?order=" + p.orderNo);
    }

    String checkout(String number, BigDecimal amount, long expiresAt, String subject, String returnQuery) {
        AlipayTradeWapPayModel model = new AlipayTradeWapPayModel();
        model.setOutTradeNo(number);
        model.setProductCode("QUICK_WAP_WAY");
        model.setTotalAmount(amount.toPlainString());
        model.setSubject(subject);
        model.setSellerId(sellerId);
        model.setTimeExpire(EXPIRY.format(Instant.ofEpochMilli(expiresAt)));
        AlipayTradeWapPayRequest request = new AlipayTradeWapPayRequest();
        request.setBizModel(model);
        request.setNotifyUrl(notifyUrl);
        request.setReturnUrl(h5Url + returnQuery);
        try {
            return client.pageExecute(request, "GET").getBody();
        } catch (AlipayApiException e) {
            throw unavailable();
        }
    }

    static class Trade {
        final String paymentNo, tradeNo, state;
        final BigDecimal amount;
        final Long channelMs;

        Trade(String paymentNo, String tradeNo, String state, String amount) {
            this(paymentNo, tradeNo, state, amount, null);
        }

        Trade(String paymentNo, String tradeNo, String state, String amount, Long channelMs) {
            this.channelMs = channelMs;
            this.paymentNo = paymentNo;
            this.tradeNo = tradeNo;
            this.state = state;
            if (amount == null || !amount.matches("[0-9]{1,22}(\\.[0-9]{1,2})?")) throw invalid();
            this.amount = new BigDecimal(amount);
        }
    }

    void verifyNotification(Map<String, String> fields) {
        requireConfigured();
        if (!"RSA2".equals(fields.get("sign_type"))
                || !appId.equals(fields.get("app_id"))
                || !sellerId.equals(fields.get("seller_id"))
                || fields.get("sign") == null) throw invalid();
        try {
            if (!AlipaySignature.rsaCheckV1(new HashMap<>(fields), publicKey, "UTF-8", "RSA2"))
                throw invalid();
        } catch (AlipayApiException | IllegalArgumentException e) {
            throw invalid();
        }
    }

    Trade notification(Map<String, String> fields) {
        verifyNotification(fields);
        return new Trade(
                fields.get("out_trade_no"),
                fields.get("trade_no"),
                fields.get("trade_status"),
                fields.get("total_amount"), channelTime(fields.get("gmt_payment")));
    }

    private static Long channelTime(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            return Instant.from(EXPIRY.parse(value)).toEpochMilli();
        } catch (DateTimeException e) {
            throw invalid();
        }
    }

    // 查单成功回包由 SDK 验签。交易不存在仅允许原商户单号重试。
    Trade query(PaymentLedger.Attempt p) {
        return query(p.paymentNo, p.appId, p.sellerId);
    }

    Trade query(String number, String expectedApp, String expectedSeller) {
        merchant(expectedApp, expectedSeller);
        AlipayTradeQueryModel model = new AlipayTradeQueryModel();
        model.setOutTradeNo(number);
        AlipayTradeQueryRequest request = new AlipayTradeQueryRequest();
        request.setBizModel(model);
        try {
            AlipayTradeQueryResponse response = client.execute(request);
            if (!response.isSuccess() && "ACQ.TRADE_NOT_EXIST".equals(response.getSubCode()))
                return null;
            if (!response.isSuccess() || !number.equals(response.getOutTradeNo()))
                throw unavailable();
            return new Trade(
                    response.getOutTradeNo(),
                    response.getTradeNo(),
                    response.getTradeStatus(),
                    response.getTotalAmount(), response.getSendPayDate() == null ? null : response.getSendPayDate().getTime());
        } catch (AlipayApiException e) {
            throw unavailable();
        }
    }

    void close(PaymentLedger.Attempt p, Trade trade) {
        merchant(p);
        close(trade);
    }

    void close(Trade trade) {
        AlipayTradeCloseModel model = new AlipayTradeCloseModel();
        model.setOutTradeNo(trade.paymentNo);
        model.setTradeNo(trade.tradeNo);
        AlipayTradeCloseRequest request = new AlipayTradeCloseRequest();
        request.setBizModel(model);
        try {
            AlipayTradeCloseResponse response = client.execute(request);
            if (!response.isSuccess()
                    || !trade.paymentNo.equals(response.getOutTradeNo())
                    || !trade.tradeNo.equals(response.getTradeNo())) throw unavailable();
        } catch (AlipayApiException e) {
            throw unavailable();
        }
    }

    private void refundMerchant(RefundLedger.Work w) {
        requireConfigured();
        if (!appId.equals(w.appId) || !sellerId.equals(w.sellerId))
            throw RefundLedger.conflict("退款商户与原收款商户不符");
    }

    void submitRefund(RefundLedger.Work w) {
        refundMerchant(w);
        AlipayTradeRefundModel model = new AlipayTradeRefundModel();
        model.setOutTradeNo(w.paymentNo);
        model.setTradeNo(w.tradeNo);
        model.setOutRequestNo(w.refundNo);
        model.setRefundAmount(w.amount.toPlainString());
        model.setRefundReason(w.reason);
        AlipayTradeRefundRequest request = new AlipayTradeRefundRequest();
        request.setBizModel(model);
        try {
            AlipayTradeRefundResponse response = client.execute(request);
            if (!response.isSuccess()
                    || !w.paymentNo.equals(response.getOutTradeNo())
                    || !w.tradeNo.equals(response.getTradeNo())) throw unavailable();
            // refund_fee 为整笔交易累计退款金额。逐笔入账以退款查询结果为准。
        } catch (AlipayApiException e) {
            throw unavailable();
        }
    }

    static class RefundConfirmation {
        final Long channelMs;
        RefundConfirmation(Long channelMs) { this.channelMs = channelMs; }
    }

    RefundConfirmation refundConfirmation(RefundLedger.Work w) {
        refundMerchant(w);
        AlipayTradeFastpayRefundQueryModel model = new AlipayTradeFastpayRefundQueryModel();
        model.setOutTradeNo(w.paymentNo);
        model.setTradeNo(w.tradeNo);
        model.setOutRequestNo(w.refundNo);
        model.setQueryOptions(Collections.singletonList("gmt_refund_pay"));
        AlipayTradeFastpayRefundQueryRequest request = new AlipayTradeFastpayRefundQueryRequest();
        request.setBizModel(model);
        try {
            AlipayTradeFastpayRefundQueryResponse response = client.execute(request);
            if (!response.isSuccess()) {
                if ("ACQ.TRADE_NOT_EXIST".equals(response.getSubCode())
                        || "ACQ.REFUND_NOT_EXIST".equals(response.getSubCode())) return null;
                throw unavailable();
            }
            String status = response.getRefundStatus();
            if (status == null || status.isEmpty()) {
                if ((response.getOutTradeNo() != null
                                && !w.paymentNo.equals(response.getOutTradeNo()))
                        || (response.getTradeNo() != null
                                && !w.tradeNo.equals(response.getTradeNo()))
                        || (response.getOutRequestNo() != null
                                && !w.refundNo.equals(response.getOutRequestNo()))) throw invalid();
                return null;
            }
            if (!"REFUND_SUCCESS".equals(status)
                    || !w.refundNo.equals(response.getOutRequestNo())
                    || !w.paymentNo.equals(response.getOutTradeNo())
                    || !w.tradeNo.equals(response.getTradeNo())) throw invalid();
            String amount = response.getRefundAmount();
            if (amount == null
                    || !amount.matches("[0-9]{1,22}(\\.[0-9]{1,2})?")
                    || w.amount.compareTo(new BigDecimal(amount)) != 0) throw invalid();
            Date paid = response.getGmtRefundPay();
            return new RefundConfirmation(paid == null ? null : paid.getTime());
        } catch (AlipayApiException e) {
            throw unavailable();
        }
    }

    static AdminProblem invalid() {
        return new AdminProblem(HttpStatus.CONFLICT, "PAYMENT_MISMATCH", "支付凭据与原账单不符");
    }

    static AdminProblem unavailable() {
        return new AdminProblem(
                HttpStatus.SERVICE_UNAVAILABLE, "ALIPAY_UNAVAILABLE", "暂时无法确认支付宝交易，请稍后查询支付结果");
    }
}
