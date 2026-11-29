package com.starcharge.server.payment;

import com.starcharge.server.admin.AdminProblem;

import io.swagger.v3.oas.annotations.media.Schema;

import org.slf4j.*;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.*;

@Service
class ChargingPayments {
    private static final Logger log = LoggerFactory.getLogger(ChargingPayments.class);
    private final PaymentLedger ledger;
    private final AlipaySandbox channel;
    private final Clock clock;

    ChargingPayments(PaymentLedger ledger, AlipaySandbox channel, Clock clock) {
        this.ledger = ledger;
        this.channel = channel;
        this.clock = clock;
    }

    public static class PaymentResult {
        @Schema(description = "商户支付单号")
        public final String paymentNo;

        @Schema(
                description = "支付状态",
                allowableValues = {"NOT_STARTED", "PENDING", "PAID", "CLOSED"})
        public final String state;

        @Schema(description = "发起付款时返回的已签名沙箱收银台地址")
        public final String checkoutUrl;

        public final BigDecimal amount;
        public final Long expiresAt;

        PaymentResult(PaymentLedger.Attempt p, String url) {
            paymentNo = p == null ? null : p.paymentNo;
            state = p == null ? "NOT_STARTED" : p.state;
            amount = p == null ? null : p.amount;
            expiresAt = p == null ? null : p.expiresAt;
            checkoutUrl = url;
        }
    }

    PaymentResult checkout(long owner, String order) {
        PaymentLedger.Attempt p = ledger.forOwner(owner, order, true);
        if (p.pending() && p.expiresAt <= clock.millis()) {
            p = reconcile(p, true);
            if ("CLOSED".equals(p.state)) p = ledger.forOwner(owner, order, true);
        }
        return new PaymentResult(p, p.pending() ? channel.checkout(p) : null);
    }

    PaymentResult query(long owner, String order) {
        PaymentLedger.Attempt p = ledger.forOwner(owner, order, false);
        if (p != null && p.pending()) p = reconcile(p, false);
        return new PaymentResult(p, null);
    }

    private PaymentLedger.Attempt reconcile(PaymentLedger.Attempt p, boolean reopenMissing) {
        AlipaySandbox.Trade trade = channel.query(p);
        if (trade == null) return reopenMissing ? ledger.renew(p) : ledger.byNumber(p.paymentNo);
        PaymentLedger.Attempt current = ledger.apply(trade);
        if (current.pending()
                && current.expiresAt <= clock.millis()
                && "WAIT_BUYER_PAY".equals(trade.state)) {
            channel.close(current, trade);
            return ledger.apply(
                    new AlipaySandbox.Trade(
                            trade.paymentNo,
                            trade.tradeNo,
                            "TRADE_CLOSED",
                            trade.amount.toPlainString()));
        }
        return current;
    }

    @Scheduled(cron = "${payment.reconciliation-cron:*/30 * * * * *}")
    public void reconcileExpired() {
        if (!channel.configured()) return;
        long now = clock.millis();
        for (PaymentLedger.Attempt p : ledger.due(now)) {
            try {
                // 遗留支付单逐步降低查单频率，车主仍可主动查单。
                long delay =
                        Math.min(
                                Duration.ofDays(1).toMillis(),
                                Math.max(
                                        Duration.ofMinutes(2).toMillis(), (now - p.expiresAt) / 4));
                if (ledger.defer(p, now, delay)) reconcile(p, false);
            } catch (AdminProblem | DataAccessException e) {
                log.warn("沙箱支付单待再次核对 {}", p.paymentNo);
            }
        }
    }
}
