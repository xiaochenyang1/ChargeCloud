package com.starcharge.server.admin;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

import java.math.BigDecimal;
import java.sql.*;
import java.time.Clock;
import java.util.*;

@Service
public class ChargingBills {
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final Clock clock;
    private final BillMeterQueries queries;
    private final ChargingCoupons coupons;

    ChargingBills(
            JdbcTemplate db,
            AdminStationService stations,
            Clock clock,
            BillMeterQueries queries,
            ChargingCoupons coupons) {
        this.coupons = coupons;
        this.queries = queries;
        this.db = db;
        this.stations = stations;
        this.clock = clock;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void settle(String order) {
        List<String> states =
                db.queryForList(
                        "SELECT state FROM charge_order WHERE order_no=? FOR UPDATE",
                        String.class,
                        order);
        if (!states.isEmpty() && "AWAITING_REVIEW".equals(states.get(0))) calculate(order);
    }

    private void calculate(String order) {
        BillCalculation bill;
        try {
            bill = new BillCalculation(db, order, clock);
        } catch (BillCalculation.Gap gap) {
            if (gap.queryDevice) queries.request(order, gap.kind, gap.at);
            db.update(
                    "UPDATE charge_order SET billing_issue=?,review_at=?,review_kind=? WHERE"
                            + " order_no=?",
                    gap.getMessage(),
                    gap.at,
                    gap.kind,
                    order);
            return;
        }
        long createdAt = clock.millis();
        BigDecimal gross = bill.electricity.add(bill.service);
        BigDecimal discount = coupons.redeem(order, gross, createdAt);
        BigDecimal payable = gross.subtract(discount);
        db.update(
                "INSERT INTO"
                    + " charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)"
                    + " VALUES(?,?,?,?,?,?,0,?,?)",
                order,
                UUID.randomUUID().toString(),
                createdAt,
                bill.energy,
                bill.electricity,
                bill.service,
                discount,
                payable);
        for (BillCalculation.Line line : bill.lines)
            db.update(
                    "INSERT INTO"
                        + " charge_order_detail(order_no,from_ms,until_ms,band,start_kwh,end_kwh,electricity_rate,service_rate,electricity_amount,service_amount)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                    order,
                    line.fromAt,
                    line.untilAt,
                    line.band,
                    line.startKwh,
                    line.endKwh,
                    line.electricityRate,
                    line.serviceRate,
                    line.electricityAmount,
                    line.serviceAmount);
        db.update(
                "UPDATE charge_order SET state=?,billing_issue=NULL,review_at=NULL,review_kind=NULL"
                        + " WHERE order_no=?",
                payable.signum() == 0 ? "COMPLETED" : "PENDING_PAYMENT",
                order);
    }

    public static class Summary {
        public String id, orderNo, stationName, deviceCode, gunNo, state, issue, reviewKind;
        public Long reviewAt, startedAt, endedAt;
        public BigDecimal startKwh, endKwh;

        Summary(ResultSet rs) throws SQLException {
            id = rs.getString("id");
            orderNo = rs.getString("order_no");
            stationName = rs.getString("station_name");
            deviceCode = rs.getString("device_code");
            gunNo = rs.getString("gun_no");
            state = rs.getString("state");
            issue = rs.getString("billing_issue");
            reviewKind = rs.getString("review_kind");
            reviewAt = rs.getObject("review_at", Long.class);
            startedAt = rs.getObject("started_ms", Long.class);
            endedAt = rs.getObject("ended_ms", Long.class);
            startKwh = rs.getBigDecimal("start_meter_kwh");
            endKwh = rs.getBigDecimal("end_meter_kwh");
        }
    }

    public static class Bill {
        public String billNo, couponName, paymentNo, tradeNo;
        public Long recordedAt;
        public long createdAt;
        public BigDecimal energyKwh,
                electricityFee,
                serviceFee,
                parkingFee,
                discountAmount,
                payable;
        public List<BillCalculation.Line> lines;

        Bill(ResultSet rs) throws SQLException {
            billNo = rs.getString("bill_no");
            couponName = rs.getString("coupon_name");
            paymentNo = rs.getString("payment_no");
            tradeNo = rs.getString("trade_no");
            recordedAt = rs.getObject("recorded_ms", Long.class);
            createdAt = rs.getLong("created_ms");
            energyKwh = rs.getBigDecimal("energy_kwh");
            electricityFee = rs.getBigDecimal("electricity_fee");
            serviceFee = rs.getBigDecimal("service_fee");
            parkingFee = rs.getBigDecimal("parking_fee");
            discountAmount = rs.getBigDecimal("discount_amount");
            payable = rs.getBigDecimal("payable");
        }
    }

    public static class Detail {
        public Summary order;
        public Bill bill;
    }

    public static class Review {
        public Detail detail;
        public List<Evidence> history;
        public boolean canReview;
    }

    public static class Evidence {
        public String kind, sourceNote, reviewer;
        public long at, createdAt;
        public BigDecimal meterKwh;
    }

    public static class Page {
        public List<Summary> items;
        public String nextBeforeId;
    }

    @Transactional(readOnly = true)
    public Detail owner(long owner, String order) {
        return load("owner_id", owner, order);
    }

    @Transactional(readOnly = true)
    public Page list(long actor, long station, Long before, int size) {
        stations.equipmentStation(actor, station, false);
        List<Summary> rows =
                db.query(
                        "SELECT * FROM charge_order WHERE station_id=? AND ended_ms IS NOT NULL AND"
                                + " id<? ORDER BY id DESC LIMIT ?",
                        (rs, i) -> new Summary(rs),
                        station,
                        before == null ? Long.MAX_VALUE : before,
                        size + 1);
        Page page = new Page();
        page.items = rows.size() > size ? rows.subList(0, size) : rows;
        page.nextBeforeId = rows.size() > size ? rows.get(size - 1).id : null;
        return page;
    }

    @Transactional(readOnly = true)
    public Review review(long actor, long station, String order) {
        stations.equipmentStation(actor, station, false);
        Review view = new Review();
        view.detail = load("station_id", station, order);
        view.canReview = stations.canManage(actor, station);
        view.history =
                db.query(
                        "SELECT e.*,a.username FROM charge_bill_evidence e JOIN sys_admin a ON"
                                + " a.id=e.admin_id WHERE order_no=? ORDER BY e.id",
                        (rs, i) -> {
                            Evidence e = new Evidence();
                            e.kind = rs.getString("kind");
                            e.at = rs.getLong("reading_ms");
                            e.meterKwh = rs.getBigDecimal("meter_kwh");
                            e.sourceNote = rs.getString("source_note");
                            e.reviewer = rs.getString("username");
                            e.createdAt = rs.getLong("created_ms");
                            return e;
                        },
                        order);
        return view;
    }

    private Detail load(String scope, long id, String order) {
        List<Summary> orders =
                db.query(
                        "SELECT * FROM charge_order WHERE " + scope + "=? AND order_no=?",
                        (rs, i) -> new Summary(rs),
                        id,
                        order);
        if (orders.isEmpty()) throw AdminProblem.notFound();
        Detail view = new Detail();
        view.order = orders.get(0);
        List<Bill> bills =
                db.query(
                        "SELECT b.*,c.name AS coupon_name,p.payment_no,p.trade_no,p.recorded_ms FROM charge_bill b LEFT JOIN payment_record p ON p.order_no=b.order_no LEFT JOIN"
                            + " charge_owner_coupon c ON c.used_order=b.order_no WHERE"
                            + " b.order_no=?",
                        (rs, i) -> new Bill(rs),
                        order);
        if (bills.isEmpty()) return view;
        view.bill = bills.get(0);
        view.bill.lines =
                db.query(
                        "SELECT * FROM charge_order_detail WHERE order_no=? ORDER BY from_ms",
                        (rs, i) -> {
                            BillCalculation.Line l = new BillCalculation.Line();
                            l.fromAt = rs.getLong("from_ms");
                            l.untilAt = rs.getLong("until_ms");
                            l.band = rs.getString("band");
                            l.startKwh = rs.getBigDecimal("start_kwh");
                            l.endKwh = rs.getBigDecimal("end_kwh");
                            l.electricityRate = rs.getBigDecimal("electricity_rate");
                            l.serviceRate = rs.getBigDecimal("service_rate");
                            l.electricityAmount = rs.getBigDecimal("electricity_amount");
                            l.serviceAmount = rs.getBigDecimal("service_amount");
                            return l;
                        },
                        order);
        return view;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Review correct(
            long actor, long station, String order, BillingController.Correction body) {
        stations.writable(actor, station);
        List<Summary> found =
                db.query(
                        "SELECT * FROM charge_order WHERE station_id=? AND order_no=? FOR UPDATE",
                        (rs, n) -> new Summary(rs),
                        station,
                        order);
        if (found.isEmpty()) throw AdminProblem.notFound();
        Summary row = found.get(0);
        if (!"AWAITING_REVIEW".equals(row.state) || row.issue == null)
            throw new AdminProblem(HttpStatus.CONFLICT, "BILL_NOT_IN_REVIEW", "订单当前没有待处理的核账问题");
        long now = clock.millis();
        boolean exclude = "EXCLUDE".equals(body.kind);
        if (body.at > now + 5000 || exclude != (body.meterKwh == null)) throw invalid();
        long created =
                db.queryForObject(
                        "SELECT created_ms FROM charge_order WHERE order_no=?", Long.class, order);
        if (body.at < created - 5000 && !exclude) throw invalid();
        if (exclude
                && db.queryForObject(
                                "SELECT (SELECT COUNT(*) FROM charge_order_energy_record WHERE"
                                    + " order_no=? AND sampled_ms=?) + (SELECT COUNT(*) FROM"
                                    + " charge_bill_evidence WHERE order_no=? AND reading_ms=? AND"
                                    + " kind='READING') + (SELECT COUNT(*) FROM"
                                    + " charge_bill_meter_query WHERE order_no=? AND reading_ms=?"
                                    + " AND kind='READING' AND result='FOUND')",
                                Integer.class,
                                order,
                                body.at,
                                order,
                                body.at,
                                order,
                                body.at)
                        == 0) throw invalid();
        db.update(
                "INSERT INTO"
                    + " charge_bill_evidence(order_no,kind,reading_ms,meter_kwh,source_note,admin_id,created_ms)"
                    + " VALUES(?,?,?,?,?,?,?)",
                order,
                body.kind,
                body.at,
                body.meterKwh,
                body.sourceNote.trim(),
                actor,
                now);
        calculate(order);
        return review(actor, station, order);
    }

    private static AdminProblem invalid() {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_BILL_EVIDENCE", "请核对补录时间、类型及电表读数");
    }
}
