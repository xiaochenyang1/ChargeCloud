package com.starcharge.server.admin;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.*;
import java.time.Clock;
import java.util.*;

/** Reconstruct a bill from immutable session evidence and the order's tariff snapshot. */
final class BillCalculation {
    static final class Gap extends Exception {
        final String kind;
        final Long at;
        boolean queryDevice;

        Gap(String issue, String kind, Long at) {
            super(issue);
            this.kind = kind;
            this.at = at;
        }
    }

    static Gap missing(String issue, String kind, Long at) {
        Gap g = new Gap(issue, kind, at);
        g.queryDevice = at != null;
        return g;
    }

    static class Line {
        public long fromAt, untilAt;
        public String band;
        public BigDecimal startKwh,
                endKwh,
                electricityRate,
                serviceRate,
                electricityAmount,
                serviceAmount;
    }

    final List<Line> lines = new ArrayList<>();
    BigDecimal energy = BigDecimal.ZERO, electricity = BigDecimal.ZERO, service = BigDecimal.ZERO;
    private Long start, end;
    private BigDecimal first, last;
    private final NavigableMap<Long, BigDecimal> readings = new TreeMap<>();
    private final SortedSet<Long> invalid = new TreeSet<>();

    BillCalculation(JdbcTemplate db, String order, Clock clock) throws Gap {
        db.query(
                "SELECT started_ms,ended_ms,start_meter_kwh,end_meter_kwh FROM charge_order WHERE"
                    + " order_no=?",
                rs -> {
                    start = rs.getObject(1, Long.class);
                    end = rs.getObject(2, Long.class);
                    first = rs.getBigDecimal(3);
                    last = rs.getBigDecimal(4);
                },
                order);
        db.query(
                "SELECT sampled_ms,meter_kwh,valid_reading FROM charge_order_energy_record WHERE"
                    + " order_no=?",
                rs -> {
                    long at = rs.getLong(1);
                    readings.put(at, rs.getBigDecimal(2));
                    if (!rs.getBoolean(3)) invalid.add(at);
                },
                order);
        db.query(
                "SELECT kind,reading_ms,meter_kwh FROM charge_bill_meter_query WHERE order_no=? AND"
                    + " result='FOUND'",
                rs -> {
                    long at = rs.getLong(2);
                    BigDecimal value = rs.getBigDecimal(3);
                    switch (rs.getString(1)) {
                        case "START":
                            if (first == null && Objects.equals(at, start)) first = value;
                            break;
                        case "END":
                            if (last == null && Objects.equals(at, end)) last = value;
                            break;
                        case "READING":
                            readings.putIfAbsent(at, value);
                            break;
                        default:
                            throw new IllegalStateException("未知的设备补读类型");
                    }
                },
                order);
        db.query(
                "SELECT kind,reading_ms,meter_kwh FROM charge_bill_evidence WHERE order_no=? ORDER"
                    + " BY id",
                rs -> {
                    long at = rs.getLong(2);
                    BigDecimal value = rs.getBigDecimal(3);
                    switch (rs.getString(1)) {
                        case "START":
                            start = at;
                            first = value;
                            break;
                        case "END":
                            end = at;
                            last = value;
                            break;
                        case "READING":
                            readings.put(at, value);
                            invalid.remove(at);
                            break;
                        case "EXCLUDE":
                            readings.remove(at);
                            invalid.remove(at);
                            break;
                        default:
                            throw new IllegalStateException("未知的核账证据类型");
                    }
                },
                order);
        if (start == null || first == null) throw missing("缺少开始供电的时间或电表读数", "START", start);
        if (end == null || last == null) throw missing("缺少结束供电的时间或最终表底", "END", end);
        if (end < start
                || last.compareTo(first) < 0
                || (end.equals(start) && first.compareTo(last) != 0))
            throw new Gap("结束记录与起始时间或读数冲突", "END", end);
        if (!invalid.isEmpty()) throw new Gap("设备采样出现电表回退，请核对原始表底", "READING", invalid.first());
        if (!readings.isEmpty() && (readings.firstKey() < start || readings.lastKey() > end))
            throw new Gap(
                    "存在会话时间范围外的采样，请核对设备记录",
                    "EXCLUDE",
                    readings.firstKey() < start ? readings.firstKey() : readings.lastKey());
        endpoint(start, first);
        endpoint(end, last);
        BigDecimal prior = first;
        for (Map.Entry<Long, BigDecimal> e : readings.entrySet()) {
            if (e.getValue().compareTo(prior) < 0)
                throw new Gap(
                        "累计电表读数回退，请核对这一时刻和前一条读数",
                        e.getKey().equals(end) ? "END" : "READING",
                        e.getKey());
            prior = e.getValue();
        }
        NavigableMap<Long, OrderMeterRates> rates =
                OrderMeterRates.timeline(db, order, start, end, clock.getZone());
        if (rates.isEmpty()) throw new Gap("建单时的费率快照不完整", null, null);
        for (Map.Entry<Long, OrderMeterRates> entry : rates.entrySet()) {
            long from = entry.getKey();
            Long next = rates.higherKey(from);
            long until = next == null ? end : next;
            BigDecimal a = boundary(from), b = boundary(until), delta = b.subtract(a);
            OrderMeterRates rate = entry.getValue();
            Line line = new Line();
            line.fromAt = from;
            line.untilAt = until;
            line.startKwh = a;
            line.endKwh = b;
            line.band = rate.band;
            line.serviceRate = rate.service;
            line.electricityRate = rate.electricity;
            line.electricityAmount = delta.multiply(rate.electricity);
            line.serviceAmount = delta.multiply(rate.service);
            lines.add(line);
            electricity = electricity.add(line.electricityAmount);
            service = service.add(line.serviceAmount);
            energy = energy.add(delta);
        }
        if (energy.compareTo(last.subtract(first)) != 0)
            throw new Gap("分段电量合计与起止表差不一致", "END", end);
        electricity = electricity.setScale(2, RoundingMode.HALF_UP);
        service = service.setScale(2, RoundingMode.HALF_UP);
    }

    private void endpoint(long at, BigDecimal meter) throws Gap {
        BigDecimal sample = readings.put(at, meter);
        if (sample != null && sample.compareTo(meter) != 0)
            throw new Gap("同一时刻的采样与启停回执表底不一致", "READING", at);
    }

    private BigDecimal boundary(long at) throws Gap {
        BigDecimal before = readings.floorEntry(at).getValue(),
                after = readings.ceilingEntry(at).getValue();
        if (before.compareTo(after) == 0) return before;
        throw missing("缺少费率分界时刻的累计电表读数", "READING", at);
    }
}
