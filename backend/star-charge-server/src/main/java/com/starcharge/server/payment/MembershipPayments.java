package com.starcharge.server.payment;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.payment.MembershipPurchases.MemberPurchase;

import io.swagger.v3.oas.annotations.media.Schema;

import org.slf4j.*;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Clock;

@Service
class MembershipPayments {
    private static final Logger log = LoggerFactory.getLogger(MembershipPayments.class);
    private final MembershipPurchases purchases;
    private final AlipaySandbox channel;
    private final Clock clock;

    MembershipPayments(MembershipPurchases purchases, AlipaySandbox channel, Clock clock) {
        this.purchases = purchases;
        this.channel = channel;
        this.clock = clock;
    }

    public static class MembershipCheckout {
        public final MemberPurchase purchase;

        @Schema(nullable = true)
        public final String checkoutUrl;

        MembershipCheckout(MemberPurchase purchase, String url) {
            this.purchase = purchase;
            this.checkoutUrl = url;
        }
    }

    MembershipCheckout checkout(long owner, String number) {
        MemberPurchase p = purchases.prepare(owner, number);
        if ("PENDING".equals(p.state) && p.checkoutUntil <= clock.millis()) p = reconcile(p, true);
        String url = null;
        if ("PENDING".equals(p.state)) {
            channel.merchant(p.appId, p.sellerId);
            url =
                    channel.checkout(
                            p.purchaseNo,
                            p.price,
                            p.checkoutUntil,
                            "会员套餐",
                            "?membership=" + p.purchaseNo);
        }
        return new MembershipCheckout(p, url);
    }

    MemberPurchase query(long owner, String number) {
        MemberPurchase p = purchases.detail(owner, number);
        return "PENDING".equals(p.state) ? reconcile(p, false) : p;
    }

    private MemberPurchase reconcile(MemberPurchase p, boolean checkout) {
        AlipaySandbox.Trade trade = channel.query(p.purchaseNo, p.appId, p.sellerId);
        if (trade == null)
            return checkout
                    ? purchases.renewCheckout(p)
                    : purchases.detail(p.ownerId, p.purchaseNo);
        MemberPurchase current = purchases.apply(trade);
        if ("PENDING".equals(current.state)
                && current.checkoutUntil <= clock.millis()
                && "WAIT_BUYER_PAY".equals(trade.state)) {
            channel.close(trade);
            return purchases.apply(
                    new AlipaySandbox.Trade(
                            trade.paymentNo,
                            trade.tradeNo,
                            "TRADE_CLOSED",
                            trade.amount.toPlainString()));
        }
        return current;
    }

    @Scheduled(cron = "${payment.reconciliation-cron:*/30 * * * * *}")
    public void reconcilePending() {
        if (!channel.configured()) return;
        long now = clock.millis();
        for (MemberPurchase p : purchases.due(now)) {
            try {
                if (purchases.defer(p, now)) reconcile(p, false);
            } catch (AdminProblem | DataAccessException e) {
                log.warn("会员购买单待再次核对 {}", p.purchaseNo);
            }
        }
    }
}
