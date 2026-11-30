package com.starcharge.server.payment;

import com.starcharge.server.admin.GrowthRules;
import com.starcharge.server.admin.GrowthRules.GrowthRule;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class ChargingGrowthLedger {
    private static final Logger log = LoggerFactory.getLogger(ChargingGrowthLedger.class);
    private final JdbcTemplate db;
    private final GrowthRules rules;

    ChargingGrowthLedger(JdbcTemplate db, GrowthRules rules) {
        this.db = db;
        this.rules = rules;
    }

    GrowthRule snapshot(long tenant) {
        return rules.current(tenant);
    }

    void earn(PaymentLedger.Attempt payment, GrowthRule rule, long recordedAt) {
        BigDecimal delta =
                payment.amount
                        .setScale(0, RoundingMode.DOWN)
                        .multiply(BigDecimal.valueOf(rule.growthPerYuan));
        if (delta.signum() == 0) return;
        db.update(
                "INSERT INTO member_growth_entry(tenant_id,order_no,payment_no,earn_payment_no,rule_version,growth_delta,recorded_ms) VALUES(?,?,?,?,?,?,?)",
                payment.tenantId,
                payment.orderNo,
                payment.paymentNo,
                payment.paymentNo,
                rule.version,
                delta,
                recordedAt);
        log.info("充电实付成长值入账，支付单 {}，成长值 {}", payment.paymentNo, delta);
    }

    void reverse(String refundNo) {
        int inserted =
                db.update(
                        "INSERT INTO member_growth_entry(tenant_id,order_no,payment_no,refund_no,rule_version,growth_delta,recorded_ms)"
                                + " SELECT tenant_id,order_no,payment_no,refund_no,rule_version,(FLOOR(net_after)-FLOOR(net_after+amount))*growth_per_yuan,recorded_ms FROM ("
                                + " SELECT e.tenant_id,e.order_no,e.payment_no,e.rule_version,v.growth_per_yuan,r.refund_no,r.amount,r.recorded_ms,"
                                + " p.amount-(SELECT SUM(other.amount) FROM refund_record other WHERE other.tenant_id=r.tenant_id AND other.payment_no=r.payment_no) AS net_after"
                                + " FROM refund_record r JOIN payment_record p ON p.payment_no=r.payment_no JOIN member_growth_entry e ON e.earn_payment_no=p.payment_no"
                                + " JOIN member_growth_rule v ON v.tenant_id=e.tenant_id AND v.version_no=e.rule_version WHERE r.refund_no=?"
                                + ") changes WHERE FLOOR(net_after)<FLOOR(net_after+amount)",
                        refundNo);
        if (inserted == 1) log.info("充电退款成长值扣回，退款单 {}", refundNo);
    }
}
