package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorRequestAudit {
    private static final ZoneOffset BEIJING = ZoneOffset.ofHours(8);
    private static final int RETENTION_DAYS = 30;
    private static final int PURGE_BATCH = 1000;
    private final JdbcTemplate db;
    private final OperatorService operators;
    private final Clock clock;

    OperatorRequestAudit(JdbcTemplate db, OperatorService operators, Clock clock) {
        this.db = db;
        this.operators = operators;
        this.clock = clock;
    }

    Long authorizedTenant(long adminId, boolean station, long scopeId) {
        List<Long> tenants = station
                ? db.queryForList("SELECT s.tenant_id FROM charge_station s WHERE s.id=? AND "
                        + AdminStationService.equipmentGrant("?"), Long.class, scopeId, adminId)
                : db.queryForList("SELECT t.id" + OperatorService.MANAGED + " AND t.id=?", Long.class, adminId, scopeId);
        return tenants.isEmpty() ? null : tenants.get(0);
    }

    void record(long tenant, Method method, String route, int status, long duration, ErrorKind error) {
        db.update("INSERT INTO sys_admin_request_log (tenant_id,http_method,route_template,http_status,duration_ms,error_kind,create_time)"
                + " VALUES (?,?,?,?,?,?,?)", tenant, method.name(), route, status, duration,
                error == null ? null : error.name(), LocalDateTime.ofInstant(clock.instant(), BEIJING).withNano(0));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RequestAuditPage list(long actor, long tenant, LocalDate from, LocalDate to, Method method,
            Integer status, boolean errorsOnly, Long beforeId, int size) {
        String name = operators.managedName(actor, tenant, false);
        StationOperations.validateRange(from, to);
        if (from.getYear() < 1000) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "起始年份不得早于 1000 年");
        }
        LocalDateTime start = from.atStartOfDay(), cutoff = cutoff();
        StringBuilder sql = new StringBuilder("SELECT id,http_method,route_template,http_status,duration_ms,error_kind,create_time"
                + " FROM sys_admin_request_log WHERE tenant_id=? AND create_time>=? AND create_time<=?");
        List<Object> args = new ArrayList<>(Arrays.asList(tenant, start.isAfter(cutoff) ? start : cutoff, to.atTime(23, 59, 59)));
        if (method != null) {
            sql.append(" AND http_method=?");
            args.add(method.name());
        }
        if (status != null) {
            sql.append(" AND http_status=?");
            args.add(status);
        }
        if (errorsOnly) sql.append(" AND error_kind IS NOT NULL");
        if (beforeId != null) {
            sql.append(" AND id<?");
            args.add(beforeId);
        }
        sql.append(" ORDER BY id DESC LIMIT ?");
        args.add(size + 1);
        List<RequestAuditEntry> items = db.query(sql.toString(), (row, index) -> new RequestAuditEntry(row.getString("id"),
                row.getString("http_method"), row.getString("route_template"), row.getInt("http_status"), row.getLong("duration_ms"),
                row.getString("error_kind"), row.getObject("create_time", LocalDateTime.class).atOffset(BEIJING)), args.toArray());
        boolean more = items.size() > size;
        if (more) items.remove(size);
        return new RequestAuditPage(name, items, more ? items.get(size - 1).id : null);
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void purgeExpired() {
        LocalDateTime cutoff = cutoff();
        List<Long> ids = db.queryForList("SELECT id FROM sys_admin_request_log WHERE create_time<? ORDER BY create_time,id LIMIT ?",
                Long.class, cutoff, PURGE_BATCH);
        if (!ids.isEmpty()) {
            List<Object> args = new ArrayList<>(ids);
            args.add(cutoff);
            db.update("DELETE FROM sys_admin_request_log WHERE id IN (" + String.join(",", Collections.nCopies(ids.size(), "?"))
                    + ") AND create_time<?", args.toArray());
        }
    }

    private LocalDateTime cutoff() {
        return LocalDateTime.ofInstant(clock.instant(), BEIJING).withNano(0).minusDays(RETENTION_DAYS);
    }

    public enum Method { GET, HEAD, POST, PUT, PATCH, DELETE }
    enum ErrorKind { SERVER_ERROR, UNHANDLED_EXCEPTION }

    public static class RequestAuditPage {
        public final String operatorName;
        public final List<RequestAuditEntry> items;
        @Schema(nullable = true, description = "有更多记录时用作下一页的 beforeId")
        public final String nextBeforeId;

        RequestAuditPage(String operatorName, List<RequestAuditEntry> items, String nextBeforeId) {
            this.operatorName = operatorName;
            this.items = items;
            this.nextBeforeId = nextBeforeId;
        }
    }

    public static class RequestAuditEntry {
        public final String id, method;
        @Schema(description = "服务端匹配的路由模板，不含请求路径变量的值")
        public final String route;
        public final int status;
        public final long durationMs;
        @Schema(nullable = true, allowableValues = {"SERVER_ERROR", "UNHANDLED_EXCEPTION"})
        public final String errorKind;
        @Schema(description = "请求结束时间，使用北京时间（+08:00）")
        public final OffsetDateTime createdAt;

        RequestAuditEntry(String id, String method, String route, int status, long durationMs, String errorKind, OffsetDateTime createdAt) {
            this.id = id;
            this.method = method;
            this.route = route;
            this.status = status;
            this.durationMs = durationMs;
            this.errorKind = errorKind;
            this.createdAt = createdAt;
        }
    }
}
