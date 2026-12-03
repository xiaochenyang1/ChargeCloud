package com.starcharge.server.station;

import com.starcharge.server.admin.AdminProblem;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;

final class StationPriceOrder {
    static final int CURSOR_LENGTH = 45;
    private static final int CURSOR_MINUTES = 10;
    private static final Pattern CURSOR = Pattern.compile("[0-9]{14}:(?:-|[0-9]{1,5}(?:\\.[0-9]{1,4})?):[1-9][0-9]{0,18}");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuuMMddHHmmss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);

    final LocalDateTime at;
    final String day;
    final String minute;
    final BigDecimal afterRate;
    final Long afterStationId;

    private StationPriceOrder(LocalDateTime at, BigDecimal afterRate, Long afterStationId) {
        this.at = at;
        this.day = at.toLocalDate().toString();
        this.minute = MINUTE.format(at);
        this.afterRate = afterRate;
        this.afterStationId = afterStationId;
    }

    static StationPriceOrder at(LocalDateTime now, String cursor) {
        if (cursor == null) return new StationPriceOrder(now, null, null);
        if (!CURSOR.matcher(cursor).matches()) throw invalidCursor();
        String[] parts = cursor.split(":");
        try {
            LocalDateTime at = LocalDateTime.parse(parts[0], TIME);
            if (at.isAfter(now) || at.plusMinutes(CURSOR_MINUTES).isBefore(now)) throw invalidCursor();
            return new StationPriceOrder(at, "-".equals(parts[1]) ? null : new BigDecimal(parts[1]), Long.valueOf(parts[2]));
        } catch (DateTimeParseException | NumberFormatException invalid) {
            throw invalidCursor();
        }
    }

    private static AdminProblem invalidCursor() {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", "价格游标无效或已过期，请刷新站点");
    }

    String cursorAfter(ListedStation station) {
        BigDecimal rate = station.currentUnitRate;
        return TIME.format(at) + ":" + (rate == null ? "-" : rate.stripTrailingZeros().toPlainString()) + ":" + station.getId();
    }
}
