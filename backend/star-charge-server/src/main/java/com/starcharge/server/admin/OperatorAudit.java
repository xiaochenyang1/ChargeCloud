package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.sql.ResultSet;
import java.sql.SQLException;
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
public class OperatorAudit {
    private static final ZoneOffset BEIJING = ZoneOffset.ofHours(8);
    private static final String QUERY = "SELECT entry.id,entry.operation,entry.create_time,entry.old_published,entry.new_published,"
            + " actor.id AS actor_id,actor.username AS actor_username, target.id AS target_id,target.username AS target_username,"
            + " station.id AS station_id,station.name AS station_name,CASE WHEN actor.id IS NOT NULL"
            + " AND (entry.target_admin_id IS NULL OR target.id IS NOT NULL)"
            + " AND (entry.station_id IS NULL OR station.id IS NOT NULL) THEN entry.reason END AS reason"
            + " FROM sys_operation_log entry"
            + " LEFT JOIN sys_admin_tenant actor_link ON actor_link.tenant_id=entry.tenant_id AND actor_link.admin_id=entry.admin_id"
            + " LEFT JOIN sys_admin actor ON actor.id=actor_link.admin_id"
            + " LEFT JOIN sys_admin_tenant target_link ON target_link.tenant_id=entry.tenant_id AND target_link.admin_id=entry.target_admin_id"
            + " LEFT JOIN sys_admin target ON target.id=target_link.admin_id"
            + " LEFT JOIN charge_station station ON station.tenant_id=entry.tenant_id AND station.id=entry.station_id"
            + " WHERE entry.tenant_id=? AND entry.create_time>=? AND entry.create_time<=?";

    private final JdbcTemplate db;
    private final OperatorService operators;

    OperatorAudit(JdbcTemplate db, OperatorService operators) {
        this.db = db;
        this.operators = operators;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperationAuditPage list(long actor, long tenant, LocalDate from, LocalDate to,
            Long actorId, Long stationId, Long targetAdminId, String operation, Long beforeId, int size) {
        String name = operators.managedName(actor, tenant, false);
        StationOperations.validateRange(from, to);
        if (from.getYear() < 1000) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_DATE_RANGE", "起始年份不得早于 1000 年");
        }
        StringBuilder sql = new StringBuilder(QUERY);
        List<Object> parameters = new ArrayList<>(Arrays.asList(tenant, from.atStartOfDay(), to.atTime(23, 59, 59)));
        filter(sql, parameters, " AND actor.id=?", actorId);
        filter(sql, parameters, " AND station.id=?", stationId);
        filter(sql, parameters, " AND target.id=?", targetAdminId);
        filter(sql, parameters, " AND entry.operation=?", operation);
        filter(sql, parameters, " AND entry.id<?", beforeId);
        sql.append(" ORDER BY entry.id DESC LIMIT ?");
        parameters.add(size + 1);
        List<OperationAuditEntry> entries = db.query(sql.toString(), (row, index) -> new OperationAuditEntry(row), parameters.toArray());
        boolean more = entries.size() > size;
        if (more) entries.remove(size);
        return new OperationAuditPage(name, entries, more ? entries.get(size - 1).id : null);
    }

    private static void filter(StringBuilder sql, List<Object> parameters, String condition, Object value) {
        if (value != null) {
            sql.append(condition);
            parameters.add(value);
        }
    }

    public static class OperationAuditPage {
        public final String operatorName;
        public final List<OperationAuditEntry> items;
        @Schema(nullable = true, description = "有更多时作为下一页的 beforeId，需沿用本页筛选条件")
        public final String nextBeforeId;

        OperationAuditPage(String operatorName, List<OperationAuditEntry> items, String nextBeforeId) {
            this.operatorName = operatorName;
            this.items = items;
            this.nextBeforeId = nextBeforeId;
        }
    }

    public static class OperationAuditEntry {
        public final String id, operation;
        @Schema(description = "日志记录时间，按北京时间解释历史数据库本地时间")
        public final OffsetDateTime createdAt;
        @Schema(nullable = true, description = "仅关联本租户成员时返回")
        public final String actorId, targetAdminId;
        @Schema(nullable = true, description = "本租户关联账号当前登录名，不是历史快照")
        public final String actorUsername, targetAdminUsername;
        @Schema(nullable = true, description = "仅关联本站群站点时返回")
        public final String stationId, stationName;
        @Schema(nullable = true, description = "本租户成员操作的既有业务说明；外部操作者或关联对象不可见时不返回")
        public final String reason;
        @Schema(nullable = true, description = "仅旧日志中存在发布状态时返回")
        public final Boolean oldPublished, newPublished;

        OperationAuditEntry(ResultSet row) throws SQLException {
            id = row.getString("id");
            operation = row.getString("operation");
            createdAt = row.getObject("create_time", LocalDateTime.class).atOffset(BEIJING);
            actorId = row.getString("actor_id");
            actorUsername = row.getString("actor_username");
            targetAdminId = row.getString("target_id");
            targetAdminUsername = row.getString("target_username");
            stationId = row.getString("station_id");
            stationName = row.getString("station_name");
            reason = row.getString("reason");
            oldPublished = row.getObject("old_published", Boolean.class);
            newPublished = row.getObject("new_published", Boolean.class);
        }
    }
}
