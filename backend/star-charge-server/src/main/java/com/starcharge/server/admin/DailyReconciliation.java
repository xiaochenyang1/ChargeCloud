package com.starcharge.server.admin;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;

@Service
public class DailyReconciliation {
    // Indexed identifiers also protect reads of statements imported before membership
    // reconciliation.
    private static final String FOREIGN_MEMBERSHIP =
            "(EXISTS (SELECT 1 FROM member_purchase m WHERE m.purchase_no=c.payment_no AND"
                + " m.tenant_id<>c.tenant_id) OR EXISTS (SELECT 1 FROM member_purchase m WHERE"
                + " m.trade_no=c.trade_no AND m.tenant_id<>c.tenant_id))";
    private static final String IN_PERIOD =
            " AND (c.bill_day BETWEEN ? AND ? OR (c.bill_day IS NULL AND"
                + " COALESCE(l.channel_ms,l.recorded_ms)>=? AND"
                + " COALESCE(l.channel_ms,l.recorded_ms)<?))";
    private final JdbcTemplate db;
    private final OperatorService operators;
    private final AdminStationService stations;
    private final Clock clock;
    private final ObjectMapper json;

    DailyReconciliation(
            JdbcTemplate db,
            OperatorService operators,
            AdminStationService stations,
            Clock clock,
            ObjectMapper json) {
        this.db = db;
        this.operators = operators;
        this.stations = stations;
        this.clock = clock;
        this.json = json;
    }

    public static class Entry {
        public String kind,
                number,
                orderNo,
                stationId,
                localPaymentNo,
                channelPaymentNo,
                localTradeNo,
                channelTradeNo,
                channelState;
        @Schema(type = "string", example = "5.46", description = "人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal localAmount, channelAmount;
        public Long recordedAt, verifiedAt, completedAt;
        public String result, reason, evidenceHash, reviewNote;

        // Omit absent fields so the digest of existing charging evidence remains reproducible.
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "可回查的本运营商会员购买单号")
        public String membershipPurchaseNo;

        @JsonInclude(JsonInclude.Include.NON_NULL)
        @Schema(description = "渠道标识指向不同业务单时为 true")
        public Boolean conflictingReferences;

        boolean successful() {
            return "REFUND".equals(kind)
                    ? Arrays.asList("退款成功", "REFUND_SUCCESS").contains(channelState)
                    : Arrays.asList("交易成功", "支付成功", "TRADE_SUCCESS", "TRADE_FINISHED")
                            .contains(channelState);
        }

        void compare(int revision, long start, long end) {
            if (revision == 0) {
                result = "WAITING";
                return;
            }
            List<String> reasons = new ArrayList<>();
            if (Boolean.TRUE.equals(conflictingReferences)) reasons.add("渠道标识指向不同业务单");
            if (localAmount == null) reasons.add("仅渠道有此笔流水");
            if (channelAmount == null) reasons.add("仅本地有此笔流水");
            if (channelAmount != null && !successful()) reasons.add("渠道状态未确认成功");
            if (localAmount != null && channelAmount != null) {
                if (localAmount.compareTo(channelAmount) != 0) reasons.add("金额不一致");
                if (!localPaymentNo.equals(channelPaymentNo)
                        || !localTradeNo.equals(channelTradeNo)) reasons.add("原支付去向或交易号不一致");
                if (verifiedAt != null && (verifiedAt < start || verifiedAt >= end))
                    reasons.add("渠道账单与已验签交易日期不一致");
            }
            result = reasons.isEmpty() ? "MATCHED" : "DIFFERENCE";
            reason = String.join("，", reasons);
        }
    }

    public static class Totals {
        @Schema(type = "string", example = "5.46", description = "人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal paid = BigDecimal.ZERO.setScale(2),
                refunded = BigDecimal.ZERO.setScale(2);

        @Schema(type = "string", example = "19.90", description = "收款中归属于会员购买单的金额，人民币元")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal membershipPaid = BigDecimal.ZERO.setScale(2);

        public int membershipPayments;

        @Schema(type = "string", example = "5.46", description = "人民币元，两位小数")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        public BigDecimal getNet() {
            return paid.subtract(refunded);
        }

        void addLocal(Entry e) {
            add(e.kind, e.localAmount, e.membershipPurchaseNo != null);
        }

        void addChannel(Entry e) {
            if (e.successful())
                add(
                        e.kind,
                        e.channelAmount,
                        e.membershipPurchaseNo != null
                                && !Boolean.TRUE.equals(e.conflictingReferences));
        }

        void add(String kind, BigDecimal amount, boolean membership) {
            if (amount == null) return;
            if ("REFUND".equals(kind)) {
                refunded = refunded.add(amount);
                return;
            }
            paid = paid.add(amount);
            if (membership) {
                membershipPaid = membershipPaid.add(amount);
                membershipPayments++;
            }
        }
    }

    public static class Report {
        public int revision, differences, openDifferences, total;
        public Totals local = new Totals(), channel = new Totals();
        public List<Entry> items = new ArrayList<>();
    }

    public static class ReviewRecord {
        public String kind, number, note, reviewer;
        public long reviewedAt;
        public Entry evidence;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int importFile(
            long actor, long tenant, LocalDate day, int expected, MultipartFile file) {
        operators.requireOperator(actor, tenant);
        Date date = Date.valueOf(day);
        byte[] bytes = AlipayStatementCsv.bytes(file);
        String digest = hash(bytes);
        List<String> current =
                db.queryForList(
                        "SELECT file_digest FROM finance_statement WHERE tenant_id=? AND"
                                + " bill_day=?",
                        String.class,
                        tenant,
                        date);
        int revision = revision(tenant, date);
        if (current.contains(digest)) {
            verifyOwnership(tenant, date);
            return revision;
        }
        if (revision != expected) throw changed();
        List<AlipayStatementCsv> parsed = AlipayStatementCsv.parse(bytes, day);
        if (revision == 0) {
            db.update(
                    "INSERT INTO"
                        + " finance_statement(tenant_id,bill_day,revision,file_digest,imported_by,imported_ms)"
                        + " VALUES(?,?,1,?,?,?)",
                    tenant,
                    date,
                    digest,
                    actor,
                    clock.millis());
        } else {
            db.update(
                    "UPDATE finance_statement SET"
                            + " revision=revision+1,file_digest=?,imported_by=?,imported_ms=? WHERE"
                            + " tenant_id=? AND bill_day=?",
                    digest,
                    actor,
                    clock.millis(),
                    tenant,
                    date);
            db.update(
                    "DELETE FROM finance_statement_line WHERE tenant_id=? AND bill_day=?",
                    tenant,
                    date);
        }
        try {
            db.batchUpdate(
                    "INSERT INTO"
                        + " finance_statement_line(tenant_id,bill_day,entry_kind,entry_no,payment_no,trade_no,amount,channel_state,completed_ms)"
                        + " VALUES(?,?,?,?,?,?,?,?,?)",
                    parsed,
                    250,
                    (ps, row) -> {
                        ps.setLong(1, tenant);
                        ps.setDate(2, date);
                        ps.setString(3, row.kind);
                        ps.setString(4, row.number);
                        ps.setString(5, row.payment);
                        ps.setString(6, row.trade);
                        ps.setBigDecimal(7, row.amount);
                        ps.setString(8, row.state);
                        ps.setLong(9, row.completed);
                    });
        } catch (org.springframework.dao.DuplicateKeyException e) {
            throw AlipayStatementCsv.invalid("同一笔渠道记录已存在，请核对交易日和单号");
        }
        verifyOwnership(tenant, date);
        operators.audit(
                actor,
                tenant,
                null,
                "FINANCE_STATEMENT_IMPORT",
                null,
                day + " / " + (revision + 1) + " / " + digest);
        return revision + 1;
    }

    private void verifyOwnership(long tenant, Date date) {
        // A shared merchant's file must not make another operator's transactions visible here.
        int foreign =
                db.queryForObject(
                        "SELECT COUNT(*) FROM finance_statement_line c LEFT JOIN payment_order p ON"
                                + " p.payment_no=c.payment_no LEFT JOIN payment_record t ON"
                                + " t.trade_no=c.trade_no LEFT JOIN refund_order r ON"
                                + " c.entry_kind='REFUND' AND r.refund_no=c.entry_no WHERE"
                                + " c.tenant_id=? AND c.bill_day=? AND (p.tenant_id<>c.tenant_id OR"
                                + " t.tenant_id<>c.tenant_id OR r.tenant_id<>c.tenant_id OR "
                                + FOREIGN_MEMBERSHIP
                                + ")",
                        Integer.class,
                        tenant,
                        date);
        if (foreign > 0) throw AlipayStatementCsv.invalid("文件包含不属于所选运营商的交易，请按运营商拆分明细");
    }

    String reportScope(long actor, long tenant, Long station) {
        if (station != null) {
            AdminStation site = stations.detail(actor, station);
            if (site == null || site.tenantId != tenant) throw AdminProblem.notFound();
            return site.getName();
        }
        return operators.access(actor).managedOperators.stream()
                .filter(o -> o.id.equals(String.valueOf(tenant)))
                .findFirst().orElseThrow(AdminProblem::notFound).name;
    }

    private int revision(long tenant, Date day) {
        return db.queryForObject(
                "SELECT COALESCE(MAX(revision),0) FROM finance_statement WHERE tenant_id=? AND"
                        + " bill_day=?",
                Integer.class,
                tenant,
                day);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Report report(
            long actor,
            long tenant,
            LocalDate day,
            Long station,
            boolean differencesOnly,
            int page,
            int size) {
        reportScope(actor, tenant, station);
        LedgerDay ledger = ledgerDays(tenant, day, day, station).get(day);
        Report report = new Report();
        report.revision = ledger.revision;
        int offset = (page - 1) * size;
        for (Entry row : ledger.rows.values()) {
            report.local.addLocal(row);
            report.channel.addChannel(row);
            boolean different = "DIFFERENCE".equals(row.result);
            if (different) {
                report.differences++;
                if (row.reviewNote == null) report.openDifferences++;
            }
            if (differencesOnly && !different) continue;
            if (report.total++ >= offset && report.items.size() < size) report.items.add(row);
        }
        return report;
    }

    static class LedgerDay {
        int revision;
        final Map<String, Entry> rows = new TreeMap<>();
        final Map<String, String> notes = new HashMap<>();
    }

    private static long midnight(LocalDate day) {
        return day.atStartOfDay(AlipayStatementCsv.ZONE).toInstant().toEpochMilli();
    }

    private static void readLocal(
            Map<LocalDate, LedgerDay> days, ResultSet rs, String kind, boolean membership)
            throws SQLException {
        Entry e = new Entry();
        e.kind = kind;
        e.number = rs.getString("entry_no");
        if (membership) e.membershipPurchaseNo = e.number;
        else {
            e.stationId = rs.getString("station_id");
            e.orderNo = rs.getString("original_order");
        }
        e.localPaymentNo = rs.getString("payment_no");
        e.localTradeNo = rs.getString("trade_no");
        e.localAmount = rs.getBigDecimal("amount");
        e.recordedAt = rs.getLong("recorded_ms");
        e.verifiedAt = rs.getObject("channel_ms", Long.class);
        Date billDay = rs.getDate("bill_day");
        LocalDate day =
                billDay == null
                        ? Instant.ofEpochMilli(e.verifiedAt == null ? e.recordedAt : e.verifiedAt)
                                .atZone(AlipayStatementCsv.ZONE)
                                .toLocalDate()
                        : billDay.toLocalDate();
        days.get(day).rows.put(kind + ":" + e.number, e);
    }

    Map<LocalDate, LedgerDay> ledgerDays(long tenant, LocalDate first, LocalDate last, Long station) {
        long start = midnight(first), end = midnight(last.plusDays(1));
        Date from = Date.valueOf(first), through = Date.valueOf(last);
        Map<LocalDate, LedgerDay> days = new LinkedHashMap<>();
        for (LocalDate day = first; !day.isAfter(last); day = day.plusDays(1)) {
            days.put(day, new LedgerDay());
        }
        db.query(
                "SELECT bill_day,revision FROM finance_statement WHERE tenant_id=? AND bill_day"
                    + " BETWEEN ? AND ?",
                rs -> {
                    days.get(rs.getDate(1).toLocalDate()).revision = rs.getInt(2);
                },
                tenant,
                from,
                through);
        for (boolean refund : Arrays.asList(false, true)) {
            String kind = refund ? "REFUND" : "PAYMENT",
                    table = refund ? "refund_record" : "payment_record",
                    number = refund ? "l.refund_no" : "l.payment_no";
            String sql =
                    "SELECT "
                            + number
                            + " AS entry_no,l.*,c.bill_day,o.order_no AS"
                            + " original_order,o.station_id FROM "
                            + table
                            + " l JOIN payment_order p ON p.payment_no=l.payment_no AND"
                            + " p.tenant_id=l.tenant_id JOIN charge_order o ON"
                            + " o.order_no=p.order_no LEFT JOIN finance_statement_line c ON"
                            + " c.entry_kind=? AND c.entry_no="
                            + number
                            + " AND c.tenant_id=l.tenant_id AND NOT "
                            + FOREIGN_MEMBERSHIP
                            + " WHERE l.tenant_id=?"
                            + IN_PERIOD;
            List<Object> args = new ArrayList<>(Arrays.asList(kind, tenant, from, through, start, end));
            if (station != null) {
                sql += " AND o.station_id=?";
                args.add(station);
            }
            db.query(
                    sql,
                    rs -> {
                        readLocal(days, rs, kind, false);
                    },
                    args.toArray());
        }
        if (station == null) {
            db.query(
                    "SELECT l.purchase_no AS entry_no,l.purchase_no AS"
                        + " payment_no,l.trade_no,l.price AS"
                        + " amount,l.recorded_ms,l.channel_ms,c.bill_day FROM member_purchase l"
                        + " LEFT JOIN finance_statement_line c ON c.tenant_id=l.tenant_id AND"
                        + " c.entry_kind='PAYMENT' AND c.entry_no=l.purchase_no AND NOT "
                            + FOREIGN_MEMBERSHIP
                            + " WHERE l.tenant_id=? AND l.state='PAID'"
                            + IN_PERIOD,
                    rs -> {
                        readLocal(days, rs, "PAYMENT", true);
                    },
                    tenant,
                    from,
                    through,
                    start,
                    end);
        }
        String channelSql =
                "SELECT c.*,o.order_no,o.station_id,m.purchase_no AS"
                    + " member_by_number,mt.purchase_no AS member_by_trade FROM"
                    + " finance_statement_line c LEFT JOIN payment_order p ON"
                    + " p.payment_no=c.payment_no AND p.tenant_id=c.tenant_id LEFT JOIN"
                    + " refund_order r ON c.entry_kind='REFUND' AND r.refund_no=c.entry_no AND"
                    + " r.tenant_id=c.tenant_id LEFT JOIN payment_record paid ON"
                    + " paid.trade_no=c.trade_no AND paid.tenant_id=c.tenant_id LEFT JOIN"
                    + " charge_order o ON o.order_no=COALESCE(r.order_no,p.order_no,paid.order_no)"
                    + " AND o.tenant_id=c.tenant_id LEFT JOIN member_purchase m ON"
                    + " m.purchase_no=c.payment_no AND m.tenant_id=c.tenant_id LEFT JOIN"
                    + " member_purchase mt ON mt.trade_no=c.trade_no AND mt.tenant_id=c.tenant_id";
        if (station != null) {
            channelSql +=
                    " LEFT JOIN charge_order pay_site ON pay_site.order_no=p.order_no LEFT JOIN"
                        + " charge_order trade_site ON trade_site.order_no=paid.order_no";
        }
        channelSql +=
                " WHERE c.tenant_id=? AND c.bill_day BETWEEN ? AND ? AND NOT " + FOREIGN_MEMBERSHIP;
        List<Object> args = new ArrayList<>(Arrays.asList(tenant, from, through));
        if (station != null) {
            // Conflicting station references require an operator to investigate the full evidence.
            channelSql +=
                    " AND m.id IS NULL AND mt.id IS NULL AND o.station_id=? AND"
                        + " (pay_site.station_id IS NULL OR pay_site.station_id=o.station_id) AND"
                        + " (trade_site.station_id IS NULL OR trade_site.station_id=o.station_id)";
            args.add(station);
        }
        db.query(
                channelSql,
                rs -> {
                    String kind = rs.getString("entry_kind"), number = rs.getString("entry_no");
                    LedgerDay ledger = days.get(rs.getDate("bill_day").toLocalDate());
                    Entry e = ledger.rows.computeIfAbsent(kind + ":" + number, k -> new Entry());
                    e.kind = kind;
                    e.number = number;
                    String byNumber = rs.getString("member_by_number"),
                            byTrade = rs.getString("member_by_trade");
                    String member = byNumber == null ? byTrade : byNumber;
                    String chargeOrder = rs.getString("order_no");
                    if (member != null
                            && (chargeOrder != null
                                    || byNumber != null
                                            && byTrade != null
                                            && !byNumber.equals(byTrade))) {
                        e.conflictingReferences = true;
                    } else if (member != null) {
                        e.membershipPurchaseNo = member;
                    } else {
                        e.stationId = rs.getString("station_id");
                        e.orderNo = chargeOrder;
                    }
                    e.channelAmount = rs.getBigDecimal("amount");
                    e.channelTradeNo = rs.getString("trade_no");
                    e.channelPaymentNo = rs.getString("payment_no");
                    e.channelState = rs.getString("channel_state");
                    e.completedAt = rs.getLong("completed_ms");
                },
                args.toArray());
        db.query(
                "SELECT bill_day,evidence_hash,note FROM finance_difference_review WHERE"
                    + " tenant_id=? AND bill_day BETWEEN ? AND ?",
                rs -> {
                    days.get(rs.getDate(1).toLocalDate())
                            .notes
                            .put(rs.getString(2), rs.getString(3));
                },
                tenant,
                from,
                through);
        days.forEach((day, ledger) -> {
            long dayStart = midnight(day), dayEnd = midnight(day.plusDays(1));
            for (Entry e : ledger.rows.values()) {
                e.compare(ledger.revision, dayStart, dayEnd);
                if ("DIFFERENCE".equals(e.result)) {
                    e.evidenceHash = hash(encode(e).getBytes(StandardCharsets.UTF_8));
                    e.reviewNote = ledger.notes.get(e.evidenceHash);
                }
            }
        });
        return days;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void review(
            long actor, long tenant, LocalDate day, ReconciliationController.Decision decision) {
        operators.requireOperator(actor, tenant);
        Date date = Date.valueOf(day);
        Entry e =
                ledgerDays(tenant, day, day, null).get(day).rows
                        .get(decision.kind + ":" + decision.number);
        if (e == null || !decision.evidenceHash.equals(e.evidenceHash)) throw changed();
        String note = decision.note.trim();
        if (note.equals(e.reviewNote)) return;
        if (e.reviewNote != null) throw changed();
        db.update(
                "INSERT INTO"
                    + " finance_difference_review(tenant_id,bill_day,entry_kind,entry_no,evidence_hash,evidence_json,note,actor_id,reviewed_ms)"
                    + " VALUES(?,?,?,?,?,?,?,?,?)",
                tenant,
                date,
                e.kind,
                e.number,
                e.evidenceHash,
                encode(e),
                note,
                actor,
                clock.millis());
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<ReviewRecord> history(long actor, long tenant, LocalDate day, int page, int size) {
        reportScope(actor, tenant, null);
        List<ReviewRecord> result = new ArrayList<>();
        int skip = (page - 1) * size;
        final int batchSize = 200;
        for (int offset = 0; ; offset += batchSize) {
            List<ReviewRecord> batch = reviewBatch(tenant, day, offset, batchSize);
            boolean last = batch.size() < batchSize;
            removeForeignMembershipReviews(tenant, batch);
            for (ReviewRecord record : batch) {
                if (skip > 0) skip--;
                else result.add(record);
                if (result.size() == size) return result;
            }
            if (last) return result;
        }
    }

    // A previously unidentified transaction may belong to a different tenant once its payment
    // arrives.
    // Resolve the identifiers in the stored evidence, even after the source CSV has been replaced.
    private void removeForeignMembershipReviews(long tenant, List<ReviewRecord> batch) {
        Set<String> references = new HashSet<>();
        for (ReviewRecord record : batch) {
            references.add(record.evidence.channelPaymentNo);
            references.add(record.evidence.channelTradeNo);
        }
        references.remove(null);
        if (references.isEmpty()) return;
        Map<String, Object> params = new HashMap<>();
        params.put("tenant", tenant);
        params.put("refs", references);
        Set<String> numbers = new TreeSet<>(String.CASE_INSENSITIVE_ORDER),
                trades = new HashSet<>();
        new NamedParameterJdbcTemplate(db)
                .query(
                        "SELECT purchase_no,trade_no FROM member_purchase WHERE tenant_id<>:tenant"
                                + " AND (purchase_no IN (:refs) OR trade_no IN (:refs))",
                        params,
                        rs -> {
                            numbers.add(rs.getString(1));
                            if (rs.getString(2) != null) trades.add(rs.getString(2));
                        });
        batch.removeIf(
                r ->
                        (r.evidence.channelPaymentNo != null
                                        && numbers.contains(r.evidence.channelPaymentNo))
                                || trades.contains(r.evidence.channelTradeNo));
    }

    private List<ReviewRecord> reviewBatch(long tenant, LocalDate day, int offset, int size) {
        return db.query(
                "SELECT r.*,a.username FROM finance_difference_review r JOIN sys_admin a ON"
                        + " a.id=r.actor_id WHERE tenant_id=? AND bill_day=? ORDER BY reviewed_ms"
                        + " DESC,entry_kind,entry_no,evidence_hash LIMIT ? OFFSET ?",
                (rs, i) -> {
                    ReviewRecord r = new ReviewRecord();
                    r.kind = rs.getString("entry_kind");
                    r.number = rs.getString("entry_no");
                    r.note = rs.getString("note");
                    r.reviewer = rs.getString("username");
                    r.reviewedAt = rs.getLong("reviewed_ms");
                    try {
                        r.evidence = json.readValue(rs.getString("evidence_json"), Entry.class);
                    } catch (JsonProcessingException ex) {
                        throw new IllegalStateException(ex);
                    }
                    return r;
                },
                tenant,
                Date.valueOf(day),
                size,
                offset);
    }

    private String encode(Entry e) {
        try {
            return json.writeValueAsString(e);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static AdminProblem changed() {
        return new AdminProblem(HttpStatus.CONFLICT, "RECONCILIATION_CHANGED", "账单或处理记录已更新，请刷新后核对");
    }

    private static String hash(byte[] bytes) {
        try {
            return new String(
                    org.springframework.security.crypto.codec.Hex.encode(
                            MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
