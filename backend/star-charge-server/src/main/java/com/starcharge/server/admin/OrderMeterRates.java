package com.starcharge.server.admin;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

final class OrderMeterRates {
    final String band;
    final BigDecimal electricity, service;

    private OrderMeterRates(String band, BigDecimal electricity, BigDecimal service) {
        this.band = band;
        this.electricity = electricity;
        this.service = service;
    }

    private boolean samePrice(OrderMeterRates other) {
        return electricity.compareTo(other.electricity) == 0
                && service.compareTo(other.service) == 0;
    }

    // Keyed by the first instant at which a band/rate applies, for [from, until).
    static NavigableMap<Long, OrderMeterRates> timeline(
            JdbcTemplate db, String order, long from, long until, ZoneId zone) {
        Map<String, NavigableMap<LocalTime, OrderMeterRates>> days = new HashMap<>();
        db.query(
                "SELECT day_key,start_time,band,electricity_rate,service_rate FROM"
                    + " charge_order_price_period WHERE order_no=?",
                rs -> {
                    days.computeIfAbsent(rs.getString(1), k -> new TreeMap<>())
                            .put(
                                    LocalTime.parse(rs.getString(2)),
                                    new OrderMeterRates(
                                            rs.getString(3),
                                            rs.getBigDecimal(4),
                                            rs.getBigDecimal(5)));
                },
                order);
        NavigableMap<Long, OrderMeterRates> result = new TreeMap<>();
        ZonedDateTime begin = Instant.ofEpochMilli(from).atZone(zone);
        LocalDate last =
                Instant.ofEpochMilli(until > from ? until - 1 : from).atZone(zone).toLocalDate();
        for (LocalDate day = begin.toLocalDate(); !day.isAfter(last); day = day.plusDays(1)) {
            NavigableMap<LocalTime, OrderMeterRates> periods =
                    days.getOrDefault(day.toString(), days.get("DAILY"));
            LocalTime lo =
                    day.equals(begin.toLocalDate()) ? begin.toLocalTime() : LocalTime.MIDNIGHT;
            if (periods == null || periods.floorKey(lo) == null) return new TreeMap<>();
            for (Map.Entry<LocalTime, OrderMeterRates> e :
                    periods.tailMap(periods.floorKey(lo), true).entrySet()) {
                long t =
                        Math.max(
                                from,
                                day.atTime(e.getKey()).atZone(zone).toInstant().toEpochMilli());
                if (t >= until && t != from) break;
                OrderMeterRates rate = e.getValue(),
                        prior = result.isEmpty() ? null : result.lastEntry().getValue();
                if (prior == null || !rate.band.equals(prior.band) || !rate.samePrice(prior))
                    result.put(t, rate);
            }
        }
        return result;
    }

    static OrderMeterRates forInterval(
            JdbcTemplate db, String order, long from, long until, ZoneId zone) {
        NavigableMap<Long, OrderMeterRates> rates = timeline(db, order, from, until, zone);
        if (rates.isEmpty()) return null;
        OrderMeterRates first = rates.firstEntry().getValue();
        for (OrderMeterRates r : rates.values()) if (!first.samePrice(r)) return null;
        return first;
    }
}
