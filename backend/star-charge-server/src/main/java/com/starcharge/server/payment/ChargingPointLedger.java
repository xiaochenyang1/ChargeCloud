package com.starcharge.server.payment;

import com.starcharge.server.admin.PointRules;
import com.starcharge.server.admin.PointRules.PointRuleVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
class ChargingPointLedger {
    private static final Logger log = LoggerFactory.getLogger(ChargingPointLedger.class);
    private final JdbcTemplate db;
    private final PointRules rules;

    ChargingPointLedger(JdbcTemplate db, PointRules rules) {
        this.db = db;
        this.rules = rules;
    }

    boolean lockMemberRules(long owner, long tenant, long now) {
        if (db.queryForList(
                        "SELECT id FROM member_purchase WHERE owner_id=? AND tenant_id=? AND state='PAID' AND ends_ms>? LIMIT 1",
                        Long.class,
                        owner,
                        tenant,
                        now)
                .isEmpty()) return false;
        db.queryForObject(
                "SELECT id FROM operator_tenant WHERE id=? FOR UPDATE", Long.class, tenant);
        return true;
    }

    void earn(String paymentNo, long tenant, long recordedAt) {
        PointRuleVersion rule = rules.effective(tenant, recordedAt);
        if (rule.pointsPerYuan == 0) return;
        int inserted =
                db.update(
                        "INSERT INTO member_point_entry(purchase_id,payment_no,points_delta,recorded_ms,rule_id)"
                                + " SELECT m.id,p.payment_no,FLOOR(p.amount)*?,p.recorded_ms,? FROM payment_record p"
                                + " JOIN charge_order o ON o.order_no=p.order_no"
                                + " JOIN member_purchase m ON m.owner_id=o.owner_id AND m.tenant_id=p.tenant_id"
                                + " WHERE p.payment_no=? AND p.amount>=1 AND m.state='PAID'"
                                + " AND m.starts_ms<=p.recorded_ms AND p.recorded_ms<m.ends_ms"
                                + " ORDER BY m.starts_ms DESC,m.id DESC LIMIT 1",
                        rule.pointsPerYuan,
                        rule.id,
                        paymentNo);
        if (inserted == 1) log.info("充电实付积分入账，支付单 {}", paymentNo);
    }

    void reverse(String refundNo) {
        int inserted =
                db.update(
                        "INSERT INTO member_point_entry(purchase_id,refund_no,points_delta,recorded_ms,rule_id)"
                                + " SELECT purchase_id,refund_no,(FLOOR(net_after)-FLOOR(net_after+amount))*rate,recorded_ms,rule_id FROM ("
                                + " SELECT e.purchase_id,e.rule_id,COALESCE(v.points_per_yuan,1) AS rate,r.refund_no,r.recorded_ms,r.amount,p.amount-(SELECT SUM(other.amount)"
                                + " FROM refund_record other WHERE other.tenant_id=r.tenant_id AND other.payment_no=r.payment_no) AS net_after"
                                + " FROM refund_record r JOIN payment_record p ON p.payment_no=r.payment_no"
                                + " JOIN member_point_entry e ON e.payment_no=p.payment_no LEFT JOIN member_point_rule v ON v.id=e.rule_id WHERE r.refund_no=?"
                                + ") changes WHERE FLOOR(net_after)<FLOOR(net_after+amount)",
                        refundNo);
        if (inserted == 1) log.info("充电退款积分冲回，退款单 {}", refundNo);
    }
}
