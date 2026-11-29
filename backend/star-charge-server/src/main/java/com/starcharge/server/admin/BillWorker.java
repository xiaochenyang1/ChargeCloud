package com.starcharge.server.admin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "billing.worker.enabled", matchIfMissing = true)
class BillWorker {
    private static final Logger log = LoggerFactory.getLogger(BillWorker.class);
    private final JdbcTemplate db;
    private final ChargingBills bills;

    BillWorker(JdbcTemplate db, ChargingBills bills) {
        this.db = db;
        this.bills = bills;
    }

    @Scheduled(initialDelay = 3000, fixedDelay = 3000)
    public void run() {
        for (String order :
                db.queryForList(
                        "SELECT order_no FROM charge_order WHERE state='AWAITING_REVIEW' AND"
                            + " billing_issue IS NULL ORDER BY id LIMIT 64",
                        String.class)) {
            try {
                bills.settle(order);
            } catch (org.springframework.dao.DataAccessException e) {
                log.error("订单核账事务失败，将重试 {}", order, e);
            }
        }
    }
}
