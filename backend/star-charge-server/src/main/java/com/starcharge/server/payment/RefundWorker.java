package com.starcharge.server.payment;

import com.starcharge.server.admin.AdminProblem;

import org.slf4j.*;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

@Component
class RefundWorker {
    private static final Logger log = LoggerFactory.getLogger(RefundWorker.class);
    private final RefundLedger ledger;
    private final AlipaySandbox channel;
    private final Clock clock;

    RefundWorker(RefundLedger ledger, AlipaySandbox channel, Clock clock) {
        this.ledger = ledger;
        this.channel = channel;
        this.clock = clock;
    }

    @Scheduled(cron = "${refund.reconciliation-cron:*/10 * * * * *}")
    public void run() {
        for (String number : ledger.due(clock.millis())) {
            try {
                process(number);
            } catch (DataAccessException e) {
                log.warn("退款单等待恢复 {}", number, e);
            }
        }
    }

    void process(String number) {
        RefundLedger.Work w = ledger.claim(number, clock.millis());
        if (w == null) return;
        try {
            AlipaySandbox.RefundConfirmation confirmed = w.attempts > 1 ? channel.refundConfirmation(w) : null;
            if (confirmed != null) {
                ledger.settle(w, confirmed.channelMs);
                return;
            }
            channel.submitRefund(w);
            ledger.later(w, null, 15000);
        } catch (AdminProblem e) {
            String issue =
                    "ALIPAY_NOT_CONFIGURED".equals(e.code) ? "等待沙箱商户配置" : "渠道结果待核对，系统将按原退款单号重试";
            ledger.later(w, issue, Math.min(1800000L, 30000L << Math.min(w.attempts - 1, 6)));
            log.warn("退款待核对 {} ({})", number, e.code);
        }
    }
}
