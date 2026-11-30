package com.starcharge.server.payment;

import com.starcharge.server.admin.*;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.Clock;
import java.util.*;

@Service
class RefundLedger {
    private final JdbcTemplate db;
    private final Clock clock;
    private final AdminStationService stations;
    private final ChargingPointLedger points;
    private final ChargingGrowthLedger growth;

    RefundLedger(
            JdbcTemplate db,
            Clock clock,
            AdminStationService stations,
            ChargingPointLedger points,
            ChargingGrowthLedger growth) {
        this.db = db;
        this.clock = clock;
        this.points = points;
        this.growth = growth;
        this.stations = stations;
    }

    static AdminProblem missing() {
        return new AdminProblem(HttpStatus.NOT_FOUND, "REFUND_NOT_FOUND", "记录不存在或未获授权");
    }

    static AdminProblem conflict(String message) {
        return new AdminProblem(HttpStatus.CONFLICT, "REFUND_CONFLICT", message);
    }

    public static class RefundItem {
        public final String refundNo, orderNo, state, reason, reviewNote, lastIssue;
        public final BigDecimal amount;
        public final long createdAt;
        public final Long reviewedAt, recordedAt;
        final long id;

        RefundItem(ResultSet r) throws SQLException {
            id = r.getLong("id");
            refundNo = r.getString("refund_no");
            orderNo = r.getString("order_no");
            state = r.getString("state");
            reason = r.getString("reason");
            reviewNote = r.getString("review_note");
            amount = r.getBigDecimal("amount");
            createdAt = r.getLong("created_ms");
            reviewedAt = r.getObject("reviewed_ms", Long.class);
            recordedAt = r.getObject("recorded_ms", Long.class);
            lastIssue = r.getString("last_issue");
        }
    }

    public static class RefundPage {
        public List<RefundItem> items;
        public String nextBeforeId;

        RefundPage(List<RefundItem> rows, int size) {
            items = rows.size() > size ? rows.subList(0, size) : rows;
            nextBeforeId = rows.size() > size ? String.valueOf(items.get(size - 1).id) : null;
        }
    }

    public static class RefundHistory extends RefundPage {
        public BigDecimal paid, refunded, reserved, available;

        RefundHistory(List<RefundItem> rows, int size) {
            super(rows, size);
        }
    }

    private static final String ITEMS =
            "SELECT f.*,r.recorded_ms FROM refund_order f LEFT JOIN refund_record r ON"
                    + " r.refund_no=f.refund_no ";

    private void scopeOrder(String column, long actor, String order, boolean lock) {
        if (db.queryForList(
                        "SELECT id FROM charge_order WHERE "
                                + column
                                + "=? AND order_no=?"
                                + (lock ? " FOR UPDATE" : ""),
                        Long.class,
                        actor,
                        order)
                .isEmpty()) throw missing();
    }

    private void readStation(long actor, long station) {
        if (stations.detail(actor, station) == null) throw missing();
    }

    @Transactional(readOnly = true)
    public RefundHistory owner(long actor, String order, long cursor, int size) {
        scopeOrder("owner_id", actor, order, false);
        return history(order, cursor, size);
    }

    @Transactional(readOnly = true)
    public RefundHistory station(long actor, long station, String order, long cursor, int size) {
        readStation(actor, station);
        scopeOrder("station_id", station, order, false);
        return history(order, cursor, size);
    }

    @Transactional(readOnly = true)
    public RefundPage pending(long actor, long station, long cursor, int size) {
        readStation(actor, station);
        return new RefundPage(
                db.query(
                        ITEMS
                                + " JOIN charge_order o ON o.order_no=f.order_no WHERE"
                                + " o.station_id=? AND f.state='REQUESTED' AND f.id<? ORDER BY f.id"
                                + " DESC LIMIT ?",
                        (rs, i) -> new RefundItem(rs),
                        station,
                        cursor,
                        size + 1),
                size);
    }

    private RefundHistory history(String order, long cursor, int size) {
        RefundHistory result =
                new RefundHistory(
                        db.query(
                                ITEMS + " WHERE f.order_no=? AND f.id<? ORDER BY f.id DESC LIMIT ?",
                                (rs, i) -> new RefundItem(rs),
                                order,
                                cursor,
                                size + 1),
                        size);
        db.query(
                "SELECT p.amount,COALESCE(SUM(CASE WHEN f.state='REFUNDED' THEN f.amount ELSE 0"
                    + " END),0) AS refunded,COALESCE(SUM(CASE WHEN f.state IN"
                    + " ('REQUESTED','PROCESSING') THEN f.amount ELSE 0 END),0) AS reserved FROM"
                    + " payment_record p LEFT JOIN refund_order f ON f.payment_no=p.payment_no"
                    + " WHERE p.order_no=? GROUP BY p.payment_no,p.amount",
                rs -> {
                    result.paid = rs.getBigDecimal("amount");
                    result.refunded = rs.getBigDecimal("refunded");
                    result.reserved = rs.getBigDecimal("reserved");
                },
                order);
        if (result.paid == null) {
            result.paid = BigDecimal.ZERO;
            result.refunded = BigDecimal.ZERO;
            result.reserved = BigDecimal.ZERO;
        }
        result.available = result.paid.subtract(result.refunded).subtract(result.reserved);
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RefundItem apply(long owner, String order, RefundController.RefundApplication body) {
        scopeOrder("owner_id", owner, order, true);
        List<RefundItem> prior =
                db.query(
                        ITEMS + " WHERE f.order_no=? AND f.request_id=?",
                        (rs, i) -> new RefundItem(rs),
                        order,
                        body.requestId.toString());
        String reason = body.reason.trim();
        if (!prior.isEmpty()) {
            RefundItem item = prior.get(0);
            if (item.amount.compareTo(body.amount) != 0 || !item.reason.equals(reason))
                throw conflict("该请求号已用于其他退款申请");
            return item;
        }
        String refund = UUID.randomUUID().toString().replace("-", "");
        int count =
                db.update(
                        "INSERT INTO"
                            + " refund_order(refund_no,tenant_id,order_no,payment_no,request_id,amount,reason,state,created_ms)"
                            + " SELECT ?,p.tenant_id,p.order_no,p.payment_no,?,?,?,'REQUESTED',?"
                            + " FROM payment_record p WHERE p.order_no=? AND p.amount >= ? +"
                            + " (SELECT COALESCE(SUM(f.amount),0) FROM refund_order f WHERE"
                            + " f.payment_no=p.payment_no AND f.state<>'REJECTED')",
                        refund,
                        body.requestId.toString(),
                        body.amount,
                        reason,
                        clock.millis(),
                        order,
                        body.amount);
        if (count != 1) throw conflict("退款金额超过原支付流水的可退金额");
        return item(refund);
    }

    private RefundItem item(String refund) {
        return db.queryForObject(
                ITEMS + " WHERE f.refund_no=?", (rs, i) -> new RefundItem(rs), refund);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public RefundItem review(
            long actor, long station, String number, RefundController.RefundDecision body) {
        AdminStation site = stations.writable(actor, station);
        List<String> orders =
                db.queryForList(
                        "SELECT f.order_no FROM refund_order f JOIN charge_order o ON"
                                + " o.order_no=f.order_no WHERE o.station_id=? AND f.refund_no=?",
                        String.class,
                        station,
                        number);
        if (orders.isEmpty()) throw missing();
        scopeOrder("station_id", station, orders.get(0), true);
        RefundItem current = item(number);
        String note = body.note.trim();
        boolean approve = body.approve;
        if (!"REQUESTED".equals(current.state)) {
            boolean alreadyApproved =
                    "PROCESSING".equals(current.state) || "REFUNDED".equals(current.state);
            if (approve == alreadyApproved && note.equals(current.reviewNote)) return current;
            throw conflict("该申请已审核，请刷新查看结果");
        }
        db.update(
                "UPDATE refund_order SET"
                        + " state=?,review_note=?,reviewed_by=?,reviewed_ms=?,next_check_ms=? WHERE"
                        + " refund_no=?",
                approve ? "PROCESSING" : "REJECTED",
                note,
                actor,
                clock.millis(),
                clock.millis(),
                number);
        db.update(
                "INSERT INTO sys_operation_log(admin_id,tenant_id,station_id,operation,reason)"
                        + " VALUES(?,?,?,?,?)",
                actor,
                site.tenantId,
                station,
                approve ? "REFUND_APPROVE" : "REFUND_REJECT",
                current.refundNo + " " + note);
        return item(number);
    }

    static class Work {
        final String refundNo, paymentNo, tradeNo, appId, sellerId, reason;
        final BigDecimal amount;
        final int attempts;

        Work(ResultSet r) throws SQLException {
            refundNo = r.getString("refund_no");
            paymentNo = r.getString("payment_no");
            tradeNo = r.getString("trade_no");
            appId = r.getString("app_id");
            sellerId = r.getString("seller_id");
            amount = r.getBigDecimal("amount");
            reason = r.getString("reason");
            attempts = r.getInt("attempts");
        }
    }

    List<String> due(long now) {
        return db.queryForList(
                "SELECT refund_no FROM refund_order WHERE state='PROCESSING' AND next_check_ms<=?"
                        + " AND lease_until_ms<=? ORDER BY next_check_ms,id LIMIT 16",
                String.class,
                now,
                now);
    }

    @Transactional
    public Work claim(String number, long now) {
        if (db.update(
                        "UPDATE refund_order SET attempts=attempts+1,lease_until_ms=? WHERE"
                                + " refund_no=? AND state='PROCESSING' AND next_check_ms<=? AND"
                                + " lease_until_ms<=?",
                        now + 120000,
                        number,
                        now,
                        now)
                == 0) return null;
        return db.queryForObject(
                "SELECT f.*,p.trade_no,a.app_id,a.seller_id FROM refund_order f JOIN payment_record"
                        + " p ON p.payment_no=f.payment_no JOIN payment_order a ON"
                        + " a.payment_no=f.payment_no WHERE f.refund_no=?",
                (rs, i) -> new Work(rs),
                number);
    }

    void later(Work w, String issue, long delay) {
        db.update(
                "UPDATE refund_order SET next_check_ms=?,lease_until_ms=0,last_issue=? WHERE"
                        + " refund_no=? AND attempts=? AND state='PROCESSING'",
                clock.millis() + delay,
                issue,
                w.refundNo,
                w.attempts);
    }

    void notifyRefund(PaymentLedger.Attempt payment, String trade, String number) {
        List<String> trades =
                db.queryForList(
                        "SELECT trade_no FROM payment_record WHERE payment_no=?",
                        String.class,
                        payment.paymentNo);
        if (trades.isEmpty() || !trades.get(0).equals(trade)) throw AlipaySandbox.invalid();
        String clause = number == null ? "" : " AND refund_no=?";
        List<Object> params = new ArrayList<>();
        params.add(payment.paymentNo);
        if (number != null) params.add(number);
        int count =
                db.queryForObject(
                        "SELECT COUNT(*) FROM refund_order WHERE payment_no=? AND state IN"
                                + " ('PROCESSING','REFUNDED')"
                                + clause,
                        Integer.class,
                        params.toArray());
        if (count == 0) throw AlipaySandbox.invalid();
        // 仅唤醒等待重试的任务，保留正在执行的任务租期。通知金额没有逐笔查单凭据的效力。
        long soon = clock.millis() + 10000;
        params.add(0, soon);
        params.add(soon);
        db.update(
                "UPDATE refund_order SET next_check_ms=? WHERE payment_no=? AND state='PROCESSING'"
                        + " AND attempts>0"
                        + clause
                        + " AND next_check_ms>? AND lease_until_ms=0",
                params.toArray());
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settle(Work w, Long channelMs) {
        db.queryForObject(
                "SELECT payment_no FROM payment_record WHERE payment_no=? FOR UPDATE",
                String.class,
                w.paymentNo);
        if (db.update(
                        "UPDATE refund_order SET state='REFUNDED',lease_until_ms=0,last_issue=NULL"
                                + " WHERE refund_no=? AND state='PROCESSING'",
                        w.refundNo)
                == 0) return;
        db.update(
                "INSERT INTO"
                    + " refund_record(refund_no,tenant_id,payment_no,trade_no,amount,recorded_ms,channel_ms)"
                    + " SELECT f.refund_no,f.tenant_id,p.payment_no,p.trade_no,f.amount,?,? FROM"
                    + " refund_order f JOIN payment_record p ON p.payment_no=f.payment_no WHERE"
                    + " f.refund_no=?",
                clock.millis(), channelMs,
                w.refundNo);
        points.reverse(w.refundNo);
        growth.reverse(w.refundNo);
    }
}
