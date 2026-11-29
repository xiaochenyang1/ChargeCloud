package com.starcharge.server.admin;

import com.starcharge.server.admin.PriceRuleController.PriceDraft;
import com.starcharge.server.admin.PriceRuleController.PricePeriod;
import com.starcharge.server.station.StationMapper;
import io.swagger.v3.oas.annotations.media.Schema;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class StationPricing {
    private static final String RULES = "SELECT id,name,revision,version_no,effective_at FROM charge_price_rule WHERE station_id=? ";
    private static final String DAILY = "DAILY";
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT);
    private final JdbcTemplate db;
    private final AdminStationService stations;
    private final OperatorService operators;
    private final Clock clock;

    public StationPricing(JdbcTemplate db, AdminStationService stations, OperatorService operators, Clock clock) {
        this.db = db;
        this.stations = stations;
        this.operators = operators;
        this.clock = clock;
    }

    private LocalDateTime now() { return LocalDateTime.now(clock).withNano(0); }

    private void requireRead(long actor, long stationId) {
        if (stations.detail(actor, stationId) == null) throw AdminProblem.notFound();
    }

    private Long activeRule(long stationId, LocalDateTime at) {
        List<Long> rows = db.queryForList("SELECT id FROM charge_price_rule WHERE station_id=? AND effective_at<=? " +
                "ORDER BY effective_at DESC LIMIT 1", Long.class, stationId, at);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private RowMapper<PriceVersion> versions(long stationId, LocalDateTime at) {
        Long active = activeRule(stationId, at);
        return (rs, row) -> new PriceVersion(rs, at, active);
    }

    private PriceVersion version(long stationId, long id) {
        List<PriceVersion> rows = db.query(RULES + "AND id=?", versions(stationId, now()), stationId, id);
        if (rows.isEmpty()) throw AdminProblem.notFound();
        return rows.get(0);
    }

    public PricePage list(long actor, long stationId, Long before, int size) {
        requireRead(actor, stationId);
        RowMapper<PriceVersion> mapper = versions(stationId, now());
        String order = "ORDER BY id DESC LIMIT ?";
        List<PriceVersion> rows = before == null ? db.query(RULES + order, mapper, stationId, size + 1) :
                db.query(RULES + "AND id<? " + order, mapper, stationId, before, size + 1);
        return new PricePage(rows, size);
    }

    public PriceDetail detail(long actor, long stationId, long id) {
        requireRead(actor, stationId);
        PriceVersion version = version(stationId, id);
        List<PricePeriod> periods = db.query("SELECT day_key,start_time,band,electricity_rate,service_rate " +
                "FROM charge_price_period WHERE rule_id=? ORDER BY CASE WHEN day_key='DAILY' THEN 0 ELSE 1 END,day_key,start_time",
                (rs, row) -> {
                    PricePeriod p = new PricePeriod();
                    String day = rs.getString("day_key");
                    p.specialDate = DAILY.equals(day) ? null : LocalDate.parse(day);
                    p.startTime = rs.getString("start_time");
                    p.band = rs.getString("band");
                    p.electricityRate = rs.getBigDecimal("electricity_rate");
                    p.serviceRate = rs.getBigDecimal("service_rate");
                    return p;
                }, id);
        return new PriceDetail(version, periods);
    }

    private String dayKey(PricePeriod p) { return p.specialDate == null ? DAILY : p.specialDate.toString(); }

    private void validateSchedule(List<PricePeriod> periods) {
        Map<String, Set<String>> starts = new HashMap<>();
        for (PricePeriod p : periods) {
            if (p.specialDate != null && (p.specialDate.getYear() < 1000 || p.specialDate.getYear() > 9999)) {
                throw invalid("节假日日期超出范围");
            }
            if (!starts.computeIfAbsent(dayKey(p), key -> new HashSet<>()).add(p.startTime)) {
                throw invalid("同一日期的时段起点不能重复");
            }
        }
        if (!starts.containsKey(DAILY)) throw invalid("请设置常规日费率");
        for (Set<String> day : starts.values()) {
            if (!day.contains("00:00")) throw invalid("常规日和每个节假日的首段均须从 00:00 开始");
        }
    }

    private static AdminProblem invalid(String message) {
        return new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PRICE_RULE", message);
    }

    private void insertPeriods(long id, List<PricePeriod> periods) {
        db.batchUpdate("INSERT INTO charge_price_period (rule_id,day_key,start_time,band,electricity_rate,service_rate) " +
                "VALUES (?,?,?,?,?,?)", periods, periods.size(), (ps, p) -> {
                    ps.setLong(1, id);
                    ps.setString(2, dayKey(p));
                    ps.setString(3, p.startTime);
                    ps.setString(4, p.band);
                    ps.setBigDecimal(5, p.electricityRate);
                    ps.setBigDecimal(6, p.serviceRate);
                });
    }

    @Transactional
    public PriceVersion create(long actor, long stationId, PriceDraft body) {
        AdminStation station = stations.writable(actor, stationId);
        validateSchedule(body.periods);
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        db.update(connection -> {
            PreparedStatement ps = connection.prepareStatement("INSERT INTO charge_price_rule (station_id,name) VALUES (?,?)",
                    Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, stationId);
            ps.setString(2, body.name.trim());
            return ps;
        }, key);
        long id = key.getKey().longValue();
        insertPeriods(id, body.periods);
        operators.audit(actor, station.tenantId, stationId, "PRICE_CREATE", null, String.valueOf(id));
        return version(stationId, id);
    }

    private AdminStation writableDraft(long actor, long stationId, long id, int revision) {
        AdminStation station = stations.writable(actor, stationId);
        List<Integer> drafts = db.queryForList("SELECT CASE WHEN version_no IS NULL THEN revision ELSE 0 END " +
                "FROM charge_price_rule WHERE station_id=? AND id=? FOR UPDATE", Integer.class, stationId, id);
        if (drafts.isEmpty()) throw AdminProblem.notFound();
        if (drafts.get(0) != revision) {
            throw new AdminProblem(HttpStatus.CONFLICT, "PRICE_DRAFT_CHANGED", "草稿已修改或发布，请刷新并核对版本");
        }
        return station;
    }

    @Transactional
    public PriceVersion edit(long actor, long stationId, long id, int revision, PriceDraft body) {
        AdminStation station = writableDraft(actor, stationId, id, revision);
        validateSchedule(body.periods);
        db.update("UPDATE charge_price_rule SET name=?,revision=revision+1 WHERE id=?", body.name.trim(), id);
        db.update("DELETE FROM charge_price_period WHERE rule_id=?", id);
        insertPeriods(id, body.periods);
        operators.audit(actor, station.tenantId, stationId, "PRICE_EDIT", null, String.valueOf(id));
        return version(stationId, id);
    }

    @Transactional
    public void delete(long actor, long stationId, long id, int revision) {
        AdminStation station = writableDraft(actor, stationId, id, revision);
        db.update("DELETE FROM charge_price_rule WHERE id=?", id);
        operators.audit(actor, station.tenantId, stationId, "PRICE_DELETE", null, String.valueOf(id));
    }

    @Transactional
    public PriceVersion publish(long actor, long stationId, long id, int revision, LocalDateTime requested) {
        AdminStation station = writableDraft(actor, stationId, id, revision);
        LocalDateTime now = now();
        LocalDateTime start = requested == null ? now : requested;
        if (start.isBefore(now) || start.getYear() > 9999) throw invalid("生效时间须为当前或未来的北京时间");
        int number = db.queryForObject("SELECT COALESCE(MAX(version_no),0)+1 FROM charge_price_rule WHERE station_id=?",
                Integer.class, stationId);
        try {
            db.update("UPDATE charge_price_rule SET version_no=?,effective_at=? WHERE id=?", number, start, id);
        } catch (DuplicateKeyException e) {
            throw new AdminProblem(HttpStatus.CONFLICT, "PRICE_TIME_TAKEN", "该站点在此时刻已有生效版本");
        }
        operators.audit(actor, station.tenantId, stationId, "PRICE_PUBLISH", null, id + " / V" + number);
        return version(stationId, id);
    }

    public CurrentPrice publicPrice(long stationId) {
        if (db.queryForList("SELECT s.id" + StationMapper.PUBLIC_STATIONS + "AND s.id=?", Long.class, stationId).isEmpty()) {
            throw AdminProblem.notFound();
        }
        return currentPrice(stationId);
    }

    public CurrentPrice currentPrice(long stationId) {
        LocalDateTime at = now();
        Long active = activeRule(stationId, at);
        if (active == null) return null;
        return db.queryForObject("SELECT r.version_no,p.band,p.electricity_rate,p.service_rate FROM charge_price_period p " +
                "JOIN charge_price_rule r ON r.id=p.rule_id WHERE p.rule_id=? AND p.day_key IN ('DAILY',?) AND p.start_time<=? " +
                "ORDER BY CASE WHEN p.day_key='DAILY' THEN 1 ELSE 0 END,p.start_time DESC LIMIT 1",
                (rs, row) -> new CurrentPrice(rs, at), active, at.toLocalDate().toString(), MINUTE.format(at));
    }

    public static class PriceVersion {
        public final String id, name;
        @Schema(description = "草稿、待生效、生效中、历史版本", allowableValues = {"DRAFT", "SCHEDULED", "ACTIVE", "SUPERSEDED"})
        public final String state;
        public final int revision;
        public final Integer versionNo;
        public final LocalDateTime effectiveAt;
        PriceVersion(ResultSet rs, LocalDateTime now, Long active) throws SQLException {
            id = rs.getString("id");
            name = rs.getString("name");
            revision = rs.getInt("revision");
            versionNo = rs.getObject("version_no", Integer.class);
            effectiveAt = rs.getObject("effective_at", LocalDateTime.class);
            if (effectiveAt == null) state = "DRAFT";
            else if (effectiveAt.isAfter(now)) state = "SCHEDULED";
            else if (active != null && active == rs.getLong("id")) state = "ACTIVE";
            else state = "SUPERSEDED";
        }
    }

    public static class PriceDetail {
        public final PriceVersion version;
        public final List<PricePeriod> periods;
        PriceDetail(PriceVersion version, List<PricePeriod> periods) { this.version = version; this.periods = periods; }
    }

    public static class PricePage {
        public final List<PriceVersion> items;
        public final String nextBeforeId;
        PricePage(List<PriceVersion> rows, int size) {
            items = rows.size() > size ? rows.subList(0, size) : rows;
            nextBeforeId = rows.size() > size ? items.get(size - 1).id : null;
        }
    }

    public static class CurrentPrice {
        public final int versionNo;
        public final String band;
        public final BigDecimal electricityRate, serviceRate;
        public final LocalDateTime quotedAt;
        CurrentPrice(ResultSet rs, LocalDateTime at) throws SQLException {
            versionNo = rs.getInt("version_no");
            band = rs.getString("band");
            electricityRate = rs.getBigDecimal("electricity_rate");
            serviceRate = rs.getBigDecimal("service_rate");
            quotedAt = at;
        }
    }
}
