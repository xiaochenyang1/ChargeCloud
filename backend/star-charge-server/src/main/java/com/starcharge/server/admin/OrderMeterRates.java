package com.starcharge.server.admin;

import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

/** A meter delta can be priced only if the same rates cover the whole half-open interval. */
final class OrderMeterRates {
    final BigDecimal electricity, service;

    private OrderMeterRates(BigDecimal electricity, BigDecimal service) {
        this.electricity = electricity;
        this.service = service;
    }

    static OrderMeterRates forInterval(
            JdbcTemplate db, String order, long from, long until, ZoneId zone) {
        Map<String, NavigableMap<LocalTime, OrderMeterRates>> days = new HashMap<>();
        db.query(
                "SELECT day_key,start_time,electricity_rate,service_rate FROM"
                        + " charge_order_price_period WHERE order_no=?",
                rs -> {
                    days.computeIfAbsent(rs.getString(1), key -> new TreeMap<>())
                            .put(
                                    LocalTime.parse(rs.getString(2)),
                                    new OrderMeterRates(rs.getBigDecimal(3), rs.getBigDecimal(4)));
                },
                order);
        LocalDateTime start = LocalDateTime.ofInstant(Instant.ofEpochMilli(from), zone),
                end = LocalDateTime.ofInstant(Instant.ofEpochMilli(until - 1), zone);
        OrderMeterRates first = null;
        for (LocalDate date = start.toLocalDate();
                !date.isAfter(end.toLocalDate());
                date = date.plusDays(1)) {
            NavigableMap<LocalTime, OrderMeterRates> periods =
                    days.getOrDefault(date.toString(), days.get("DAILY"));
            LocalTime lo =
                    date.equals(start.toLocalDate()) ? start.toLocalTime() : LocalTime.MIDNIGHT;
            LocalTime hi = date.equals(end.toLocalDate()) ? end.toLocalTime() : LocalTime.MAX;
            if (periods == null || periods.floorKey(lo) == null) return null;
            for (OrderMeterRates rates :
                    periods.subMap(periods.floorKey(lo), true, hi, true).values()) {
                if (first == null) first = rates;
                else if (first.electricity.compareTo(rates.electricity) != 0
                        || first.service.compareTo(rates.service) != 0) return null;
            }
        }
        return first;
    }
}
