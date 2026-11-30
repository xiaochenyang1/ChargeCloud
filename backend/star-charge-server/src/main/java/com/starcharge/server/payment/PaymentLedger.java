package com.starcharge.server.payment;

import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.GrowthRules.GrowthRule;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.*;
import java.util.*;

@Service
class PaymentLedger {
    private static final long WINDOW = Duration.ofMinutes(15).toMillis();
    private final JdbcTemplate db;
    private final Clock clock;
    private final AlipaySandbox channel;
    private final ChargingPointLedger points;
    private final ChargingGrowthLedger growth;

    PaymentLedger(
            JdbcTemplate db,
            Clock clock,
            AlipaySandbox channel,
            ChargingPointLedger points,
            ChargingGrowthLedger growth) {
        this.db = db;
        this.clock = clock;
        this.channel = channel;
        this.points = points;
        this.growth = growth;
    }

    static class Attempt {
        final String paymentNo, orderNo, appId, sellerId, state;
        final BigDecimal amount;
        final long tenantId, expiresAt;

        Attempt(ResultSet rs) throws SQLException {
            paymentNo = rs.getString("payment_no");
            orderNo = rs.getString("order_no");
            appId = rs.getString("app_id");
            sellerId = rs.getString("seller_id");
            state = rs.getString("state");
            amount = rs.getBigDecimal("amount");
            tenantId = rs.getLong("tenant_id");
            expiresAt = rs.getLong("expires_ms");
        }

        boolean pending() {
            return "PENDING".equals(state);
        }
    }

    private Attempt latest(String order) {
        List<Attempt> rows =
                db.query(
                        "SELECT * FROM payment_order WHERE order_no=? ORDER BY id DESC LIMIT 1",
                        (rs, i) -> new Attempt(rs),
                        order);
        return rows.isEmpty() ? null : rows.get(0);
    }

    Attempt byNumber(String number) {
        List<Attempt> rows =
                db.query(
                        "SELECT * FROM payment_order WHERE payment_no=?",
                        (rs, i) -> new Attempt(rs),
                        number);
        if (rows.isEmpty() || !rows.get(0).paymentNo.equals(number)) throw AlipaySandbox.invalid();
        return rows.get(0);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Attempt forOwner(long owner, String order, boolean checkout) {
        List<String> states =
                db.queryForList(
                        "SELECT state FROM charge_order WHERE owner_id=? AND order_no=? FOR UPDATE",
                        String.class,
                        owner,
                        order);
        if (states.isEmpty())
            throw new AdminProblem(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "订单不存在或未获授权");
        Attempt previous = latest(order);
        if (!checkout || previous != null && "PAID".equals(previous.state)) return previous;
        if (!"PENDING_PAYMENT".equals(states.get(0)))
            throw new AdminProblem(HttpStatus.CONFLICT, "ORDER_NOT_PAYABLE", "本单当前无需付款");
        channel.requireConfigured();
        if (previous != null && previous.pending()) return previous;
        String number = UUID.randomUUID().toString().replace("-", "");
        long now = clock.millis();
        int created =
                db.update(
                        "INSERT INTO"
                            + " payment_order(payment_no,order_no,tenant_id,active_order,amount,app_id,seller_id,state,created_ms,expires_ms,next_check_ms)"
                            + " SELECT"
                            + " ?,b.order_no,o.tenant_id,b.order_no,b.payable,?,?,'PENDING',?,?,?"
                            + " FROM charge_bill b JOIN charge_order o ON o.order_no=b.order_no"
                            + " WHERE b.order_no=? AND b.payable>0",
                        number,
                        channel.appId,
                        channel.sellerId,
                        now,
                        now + WINDOW,
                        now + WINDOW,
                        order);
        if (created != 1) throw AlipaySandbox.invalid();
        return byNumber(number);
    }

    // 渠道未找到交易时，只能延长同一商户单号的收银台有效期。
    Attempt renew(Attempt checked) {
        long expires = clock.millis() + WINDOW;
        db.update(
                "UPDATE payment_order SET expires_ms=?,next_check_ms=? WHERE payment_no=? AND"
                        + " state='PENDING' AND expires_ms=?",
                expires,
                expires,
                checked.paymentNo,
                checked.expiresAt);
        return byNumber(checked.paymentNo);
    }

    List<Attempt> due(long now) {
        return db.query(
                "SELECT * FROM payment_order WHERE state='PENDING' AND next_check_ms<=? ORDER BY"
                        + " next_check_ms,id LIMIT 16",
                (rs, i) -> new Attempt(rs),
                now);
    }

    boolean defer(Attempt p, long now, long delay) {
        return db.update(
                        "UPDATE payment_order SET next_check_ms=? WHERE payment_no=? AND"
                                + " state='PENDING' AND next_check_ms<=?",
                        now + delay,
                        p.paymentNo,
                        now)
                == 1;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Attempt apply(AlipaySandbox.Trade trade) {
        Attempt initial = byNumber(trade.paymentNo);
        String orderState =
                db.queryForObject(
                        "SELECT state FROM charge_order WHERE order_no=? FOR UPDATE",
                        String.class,
                        initial.orderNo);
        Attempt p = byNumber(trade.paymentNo);
        channel.merchant(p);
        BigDecimal payable =
                db.queryForObject(
                        "SELECT payable FROM charge_bill WHERE order_no=?",
                        BigDecimal.class,
                        p.orderNo);
        if (p.amount.compareTo(trade.amount) != 0
                || p.amount.compareTo(payable) != 0
                || trade.tradeNo == null
                || !trade.tradeNo.matches("[0-9]{1,64}")) throw AlipaySandbox.invalid();
        boolean paid = "TRADE_SUCCESS".equals(trade.state) || "TRADE_FINISHED".equals(trade.state);
        boolean closed = "TRADE_CLOSED".equals(trade.state);
        if (!paid && !closed && !"WAIT_BUYER_PAY".equals(trade.state))
            throw AlipaySandbox.invalid();
        if ("PAID".equals(p.state)) {
            String recorded =
                    db.queryForObject(
                            "SELECT trade_no FROM payment_record WHERE payment_no=?",
                            String.class,
                            p.paymentNo);
            if (!trade.tradeNo.equals(recorded)) throw AlipaySandbox.invalid();
            if (paid && trade.channelMs != null) {
                db.update("UPDATE payment_record SET channel_ms=? WHERE payment_no=? AND channel_ms IS NULL", trade.channelMs, p.paymentNo);
            }
            return p;
        }
        if (!p.pending() && paid) throw AlipaySandbox.invalid();
        if (!p.pending() || (!paid && !closed)) return p;
        if (paid) {
            if (!"PENDING_PAYMENT".equals(orderState)) throw AlipaySandbox.invalid();
            long owner =
                    db.queryForObject(
                            "SELECT id FROM charge_owner WHERE id=(SELECT owner_id FROM charge_order WHERE order_no=?) FOR UPDATE",
                            Long.class,
                            p.orderNo);
            boolean hasMembership =
                    p.amount.compareTo(BigDecimal.ONE) >= 0
                            && points.lockMemberRules(owner, p.tenantId, clock.millis());
            GrowthRule growthRule = growth.snapshot(p.tenantId);
            long recordedAt = clock.millis();
            db.update(
                    "INSERT INTO"
                            + " payment_record(payment_no,tenant_id,order_no,trade_no,amount,recorded_ms,channel_ms)"
                            + " VALUES(?,?,?,?,?,?,?)",
                    p.paymentNo,
                    p.tenantId,
                    p.orderNo,
                    trade.tradeNo,
                    p.amount,
                    recordedAt,
                    trade.channelMs);
            if (hasMembership) points.earn(p.paymentNo, p.tenantId, recordedAt);
            growth.earn(p, growthRule, recordedAt);
            db.update("UPDATE charge_order SET state='COMPLETED' WHERE order_no=?", p.orderNo);
        }
        db.update(
                "UPDATE payment_order SET state=?,active_order=NULL WHERE payment_no=?",
                paid ? "PAID" : "CLOSED",
                p.paymentNo);
        return byNumber(p.paymentNo);
    }
}
