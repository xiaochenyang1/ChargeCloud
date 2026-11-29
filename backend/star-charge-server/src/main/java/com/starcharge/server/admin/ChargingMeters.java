package com.starcharge.server.admin;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.DeviceMeterController.*;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.*;
import java.sql.*;
import java.time.Clock;
import java.util.List;

import javax.validation.Validator;

@Service
public class ChargingMeters {
    private final JdbcTemplate db;
    private final DeviceReportAuth auth;
    private final ObjectMapper json;
    private final Validator validator;
    private final Clock clock;
    private final long freshMs;

    ChargingMeters(
            JdbcTemplate db,
            DeviceReportAuth auth,
            ObjectMapper json,
            Validator validator,
            Clock clock,
            @Value("${DEVICE_HEARTBEAT_TIMEOUT_SECONDS:45}") int timeout) {
        this.db = db;
        this.auth = auth;
        this.json = json;
        this.validator = validator;
        this.clock = clock;
        freshMs = timeout * 1000L;
    }

    @Transactional
    public Disposition accept(String code, String signature, String report) {
        DeviceReportAuth.Device device = auth.lockAndVerify(code, "meter\n", signature, report);
        Sample s;
        try {
            s = json.readValue(report, Sample.class);
        } catch (JsonProcessingException e) {
            throw invalid();
        }
        if (s == null || !validator.validate(s).isEmpty()) throw invalid();
        if (!device.wasOnline) return Disposition.INACTIVE_SESSION;
        String number = s.orderNo.toString();
        List<Snapshot> orders =
                db.query(
                        "SELECT o.order_no,o.state,o.started_ms,o.start_meter_kwh,TRUE AS online"
                            + " FROM charge_order o JOIN charge_start_command c ON"
                            + " c.order_no=o.order_no JOIN charge_gun g ON g.id=o.active_gun_id"
                            + " WHERE o.order_no=? AND o.device_id=? AND o.gun_no=? AND"
                            + " c.session_id=? AND o.state IN ('CHARGING','STOPPING') AND"
                            + " g.gun_status='CHARGING'",
                        (rs, i) -> new Snapshot(rs),
                        number,
                        device.id,
                        s.gunNo,
                        s.sessionId.toString());
        if (orders.isEmpty()) return Disposition.INACTIVE_SESSION;
        Snapshot order = orders.get(0);
        if (s.sampledAt < order.startedAt || s.sampledAt > clock.millis() + 5000)
            return Disposition.INVALID_TIME;
        Reading latest = latest(number, false);
        if (latest != null && s.sampledAt <= latest.at) {
            Reading existing = latest;
            if (s.sampledAt < latest.at) {
                List<Reading> past =
                        db.query(
                                "SELECT * FROM charge_order_energy_record WHERE order_no=? AND"
                                        + " sampled_ms=?",
                                (rs, i) -> new Reading(rs),
                                number,
                                s.sampledAt);
                if (past.isEmpty()) return Disposition.OUT_OF_ORDER;
                existing = past.get(0);
            }
            return existing.same(s) ? Disposition.DUPLICATE : Disposition.CONFLICT;
        }
        Reading lastValid = latest != null && !latest.valid ? latest(number, true) : latest;
        long from = lastValid == null ? order.startedAt : lastValid.at;
        BigDecimal delta =
                s.meterKwh.subtract(lastValid == null ? order.startMeterKwh : lastValid.meter);
        if (s.sampledAt == from && delta.signum() > 0) return Disposition.INVALID_TIME;
        boolean valid = delta.signum() >= 0;
        String issue = latest == null ? null : latest.issue;
        BigDecimal electricity = latest == null ? BigDecimal.ZERO : latest.electricity,
                service = latest == null ? BigDecimal.ZERO : latest.service;
        if (!valid) issue = "METER_ROLLBACK";
        if (issue == null && delta.signum() > 0) {
            OrderMeterRates rates =
                    OrderMeterRates.forInterval(db, number, from, s.sampledAt, clock.getZone());
            if (rates == null) issue = "MISSING_BOUNDARY";
            else {
                electricity = electricity.add(delta.multiply(rates.electricity));
                service = service.add(delta.multiply(rates.service));
            }
        }
        db.update(
                "INSERT INTO"
                    + " charge_order_energy_record(order_no,sampled_ms,meter_kwh,power_kw,voltage_v,current_a,valid_reading,electricity_subtotal,service_subtotal,price_issue)"
                    + " VALUES(?,?,?,?,?,?,?,?,?,?)",
                number,
                s.sampledAt,
                s.meterKwh,
                s.powerKw,
                s.voltageV,
                s.currentA,
                valid,
                issue == null ? electricity : null,
                issue == null ? service : null,
                issue);
        return valid ? Disposition.ACCEPTED : Disposition.METER_ROLLBACK;
    }

    private static AdminProblem invalid() {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_METER_SAMPLE", "请检查采样时间、会话及计量值");
    }

    private Reading latest(String number, boolean validOnly) {
        List<Reading> results =
                db.query(
                        "SELECT * FROM charge_order_energy_record WHERE order_no=? "
                                + (validOnly ? "AND valid_reading=TRUE " : "")
                                + "ORDER BY sampled_ms DESC LIMIT 1",
                        (rs, i) -> new Reading(rs),
                        number);
        return results.isEmpty() ? null : results.get(0);
    }

    @Transactional(readOnly = true)
    public Snapshot snapshot(long owner, String number) {
        List<Snapshot> orders =
                db.query(
                        "SELECT"
                            + " o.order_no,o.state,o.started_ms,o.start_meter_kwh,(d.connection_status='ONLINE'"
                            + " AND d.heartbeat_until>CURRENT_TIMESTAMP(3)) AS online FROM"
                            + " charge_order o JOIN charge_device d ON d.id=o.device_id JOIN"
                            + " charge_owner u ON u.id=o.owner_id WHERE o.order_no=? AND u.id=? AND"
                            + " u.enabled=TRUE",
                        (rs, i) -> new Snapshot(rs),
                        number,
                        owner);
        if (orders.isEmpty()) throw AdminProblem.notFound();
        Snapshot view = orders.get(0);
        Reading last = latest(number, false);
        if (last != null) {
            view.priceIssue = last.issue;
            Reading good = last.valid ? last : latest(number, true);
            if (good != null) {
                view.sampledAt = good.at;
                view.meterKwh = good.meter;
                view.energyKwh = good.meter.subtract(view.startMeterKwh);
                view.powerKw = good.power;
                view.voltageV = good.voltage;
                view.currentA = good.current;
                view.durationSeconds = (good.at - view.startedAt) / 1000;
                view.fresh =
                        last.valid
                                && view.online
                                && ("CHARGING".equals(view.state) || "STOPPING".equals(view.state))
                                && good.at > clock.millis() - freshMs;
            }
            if (last.issue == null) {
                view.electricityFee = last.electricity.setScale(2, RoundingMode.HALF_UP);
                view.serviceFee = last.service.setScale(2, RoundingMode.HALF_UP);
                view.estimatedAmount = view.electricityFee.add(view.serviceFee);
            }
        }
        return view;
    }

    private static class Reading {
        final long at;
        final boolean valid;
        final BigDecimal meter, power, voltage, current, electricity, service;
        final String issue;

        Reading(ResultSet rs) throws SQLException {
            at = rs.getLong("sampled_ms");
            valid = rs.getBoolean("valid_reading");
            meter = rs.getBigDecimal("meter_kwh");
            power = rs.getBigDecimal("power_kw");
            voltage = rs.getBigDecimal("voltage_v");
            current = rs.getBigDecimal("current_a");
            electricity = rs.getBigDecimal("electricity_subtotal");
            service = rs.getBigDecimal("service_subtotal");
            issue = rs.getString("price_issue");
        }

        boolean same(Sample s) {
            return meter.compareTo(s.meterKwh) == 0
                    && power.compareTo(s.powerKw) == 0
                    && voltage.compareTo(s.voltageV) == 0
                    && current.compareTo(s.currentA) == 0;
        }
    }

    public static class Snapshot {
        public final String orderNo, state;
        public final Long startedAt;
        public final boolean online;
        public final BigDecimal startMeterKwh;
        public Long sampledAt, durationSeconds;
        public BigDecimal meterKwh,
                energyKwh,
                powerKw,
                voltageV,
                currentA,
                electricityFee,
                serviceFee,
                estimatedAmount;
        public boolean fresh;
        public String priceIssue;

        Snapshot(ResultSet rs) throws SQLException {
            orderNo = rs.getString("order_no");
            state = rs.getString("state");
            startedAt = rs.getObject("started_ms", Long.class);
            startMeterKwh = rs.getBigDecimal("start_meter_kwh");
            online = rs.getBoolean("online");
        }
    }
}
