package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorLoginAudit {
    private static final ZoneOffset BEIJING = ZoneOffset.ofHours(8);
    private final JdbcTemplate db;
    private final OperatorService operators;

    OperatorLoginAudit(JdbcTemplate db, OperatorService operators) {
        this.db = db;
        this.operators = operators;
    }

    void record(String username, boolean success, Instant occurredAt, Long adminId) {
        db.update("INSERT INTO sys_login_log (username, success, create_time, admin_id, tenant_id) VALUES (?,?,?,?,"
                + "(SELECT CASE WHEN COUNT(*)=1 THEN MIN(link.tenant_id) END FROM sys_admin_tenant link"
                + " WHERE link.admin_id=? AND NOT EXISTS (SELECT 1 FROM sys_platform_admin platform WHERE platform.admin_id=link.admin_id)))",
                username, success, LocalDateTime.ofInstant(occurredAt, BEIJING).withNano(0), adminId, adminId);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public LoginAuditPage list(long actor, long tenant, LocalDate from, LocalDate to,
            Long adminId, Boolean success, Long beforeId, int size) {
        String operatorName = operators.managedName(actor, tenant, false);
        StationOperations.validateRange(from, to);
        if (from.getYear() < 1000) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "起始年份不得早于 1000 年");
        }
        StringBuilder sql = new StringBuilder("SELECT id,admin_id,username,success,create_time FROM sys_login_log"
                + " WHERE tenant_id=? AND create_time>=? AND create_time<=?");
        List<Object> args = new ArrayList<>(Arrays.asList(tenant, from.atStartOfDay(), to.atTime(23, 59, 59)));
        if (adminId != null) {
            sql.append(" AND admin_id=?");
            args.add(adminId);
        }
        if (success != null) {
            sql.append(" AND success=?");
            args.add(success);
        }
        if (beforeId != null) {
            sql.append(" AND id<?");
            args.add(beforeId);
        }
        sql.append(" ORDER BY id DESC LIMIT ?");
        args.add(size + 1);
        List<LoginAuditEntry> items = db.query(sql.toString(), (row, index) -> new LoginAuditEntry(
                row.getString("id"), row.getString("admin_id"), row.getString("username"), row.getBoolean("success"),
                row.getObject("create_time", LocalDateTime.class).atOffset(BEIJING)), args.toArray());
        boolean more = items.size() > size;
        if (more) items.remove(size);
        return new LoginAuditPage(operatorName, items, more ? items.get(size - 1).id : null);
    }

    public static class LoginAuditPage {
        public final String operatorName;
        public final List<LoginAuditEntry> items;
        @Schema(nullable = true, description = "有更多记录时用作下一页的 beforeId")
        public final String nextBeforeId;

        LoginAuditPage(String operatorName, List<LoginAuditEntry> items, String nextBeforeId) {
            this.operatorName = operatorName;
            this.items = items;
            this.nextBeforeId = nextBeforeId;
        }
    }

    public static class LoginAuditEntry {
        public final String id, adminId;
        @Schema(description = "登录事件发生时的账号名，不因后续改名而变化")
        public final String username;
        public final boolean success;
        @Schema(description = "登录事件发生时间，使用北京时间（+08:00）")
        public final OffsetDateTime createdAt;

        LoginAuditEntry(String id, String adminId, String username, boolean success, OffsetDateTime createdAt) {
            this.id = id;
            this.adminId = adminId;
            this.username = username;
            this.success = success;
            this.createdAt = createdAt;
        }
    }
}
