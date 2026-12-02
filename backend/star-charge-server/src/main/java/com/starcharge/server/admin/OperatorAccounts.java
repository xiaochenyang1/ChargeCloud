package com.starcharge.server.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorAccounts {
    private static final String TENANT_ROLES = " FROM sys_admin_role member_role JOIN sys_role role_def ON role_def.id=member_role.role_id"
            + " WHERE member_role.admin_id=a.id AND member_role.tenant_id=tenant_link.tenant_id AND role_def.role_code";
    private static final String CAN_EDIT = "NOT EXISTS (SELECT 1 FROM sys_platform_admin platform_grant WHERE platform_grant.admin_id=a.id)"
            + " AND NOT EXISTS (SELECT 1 FROM sys_admin_tenant other_link WHERE other_link.admin_id=a.id AND other_link.tenant_id<>tenant_link.tenant_id)"
            + " AND NOT EXISTS (SELECT 1" + TENANT_ROLES + "<>'STATION_MANAGER')";
    private static final String SELECT = "SELECT a.id,a.username,a.enabled,CASE WHEN EXISTS (SELECT 1" + TENANT_ROLES
            + "='OPERATOR_ADMIN') THEN 'OPERATOR_ADMIN' ELSE 'STATION_MANAGER' END AS account_role,"
            + " CASE WHEN " + CAN_EDIT + " THEN 1 ELSE 0 END AS manageable"
            + " FROM sys_admin_tenant tenant_link JOIN sys_admin a ON a.id=tenant_link.admin_id WHERE tenant_link.tenant_id=?"
            + " AND EXISTS (SELECT 1" + TENANT_ROLES + " IN ('OPERATOR_ADMIN','STATION_MANAGER'))";
    private static final RowMapper<OperatorAccount> ACCOUNT = (row, index) -> new OperatorAccount(row.getString("id"),
            row.getString("username"), row.getBoolean("enabled"), Role.valueOf(row.getString("account_role")), row.getBoolean("manageable"));
    private final JdbcTemplate db;
    private final OperatorService operators;

    OperatorAccounts(JdbcTemplate db, OperatorService operators) {
        this.db = db;
        this.operators = operators;
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public OperatorAccountPage list(long actor, long tenant, Long beforeId, int size) {
        String name = operators.managedName(actor, tenant, false);
        String limit = " ORDER BY a.id DESC LIMIT ?";
        List<OperatorAccount> rows = beforeId == null ? db.query(SELECT + limit, ACCOUNT, tenant, size + 1)
                : db.query(SELECT + " AND a.id<?" + limit, ACCOUNT, tenant, beforeId, size + 1);
        boolean more = rows.size() > size;
        if (more) rows.remove(size);
        return new OperatorAccountPage(name, rows, more ? rows.get(size - 1).id : null);
    }

    @Transactional
    public OperatorAccount create(long actor, long tenant, OperatorAccountController.CreateStationAccount body) {
        operators.requireOperator(actor, tenant);
        if (db.queryForList("SELECT id FROM charge_station WHERE tenant_id=? AND id=? FOR UPDATE", Long.class, tenant, body.stationId).isEmpty()) {
            throw AdminProblem.notFound();
        }
        long id = operators.createMember(tenant, body.username, body.password, "STATION_MANAGER");
        db.update("INSERT INTO sys_admin_station(admin_id,tenant_id,station_id) VALUES(?,?,?)", id, tenant, body.stationId);
        operators.audit(actor, tenant, body.stationId, "STATION_ACCOUNT_CREATE", id, body.reason.trim());
        return find(tenant, id, false);
    }

    @Transactional
    public OperatorAccount rename(long actor, long tenant, long id, OperatorAccountController.RenameStationAccount body) {
        OperatorAccount current = writable(actor, tenant, id);
        if (current.username.equals(body.username)) return current;
        db.update("UPDATE sys_admin SET username=? WHERE id=?", body.username, id);
        operators.audit(actor, tenant, null, "STATION_ACCOUNT_RENAME", id,
                current.username + " → " + body.username + "：" + body.reason.trim());
        return find(tenant, id, false);
    }

    @Transactional
    public OperatorAccount enable(long actor, long tenant, long id, OperatorAccountController.SetStationAccountStatus body) {
        OperatorAccount current = writable(actor, tenant, id);
        if (current.enabled == body.enabled) return current;
        db.update("UPDATE sys_admin SET enabled=?, auth_version=auth_version+? WHERE id=?", body.enabled, body.enabled ? 0 : 1, id);
        operators.audit(actor, tenant, null, body.enabled ? "STATION_ACCOUNT_ENABLE" : "STATION_ACCOUNT_DISABLE", id, body.reason.trim());
        return find(tenant, id, false);
    }

    @Transactional
    public OperatorAccount reset(long actor, long tenant, long id, OperatorAccountController.ResetStationAccountPassword body) {
        OperatorAccount current = writable(actor, tenant, id);
        db.update("UPDATE sys_admin SET password_hash=?, failed_attempts=0, locked_until=NULL, auth_version=auth_version+1 WHERE id=?",
                operators.encodePassword(body.password), id);
        operators.audit(actor, tenant, null, "STATION_ACCOUNT_PASSWORD_RESET", id, body.reason.trim());
        return current;
    }

    private OperatorAccount writable(long actor, long tenant, long id) {
        operators.requireOperator(actor, tenant);
        OperatorAccount target = find(tenant, id, true);
        if (!target.manageable || actor == id) throw AdminProblem.notFound();
        return target;
    }

    private OperatorAccount find(long tenant, long id, boolean lock) {
        return db.query(SELECT + " AND a.id=?" + (lock ? " FOR UPDATE" : ""), ACCOUNT, tenant, id)
                .stream().findFirst().orElseThrow(AdminProblem::notFound);
    }

    public enum Role { OPERATOR_ADMIN, STATION_MANAGER }

    public static class OperatorAccount {
        public final String id, username;
        public final boolean enabled;
        public final Role role;
        @Schema(description = "仅有站长角色、仅属于该运营商且不具备平台权限的账号允许维护")
        public final boolean manageable;

        OperatorAccount(String id, String username, boolean enabled, Role role, boolean manageable) {
            this.id = id;
            this.username = username;
            this.enabled = enabled;
            this.role = role;
            this.manageable = manageable;
        }
    }

    public static class OperatorAccountPage {
        public final String operatorName;
        public final List<OperatorAccount> items;
        @Schema(nullable = true, description = "有更多时，以此作为下一页的 beforeId；否则为 null")
        public final String nextBeforeId;

        OperatorAccountPage(String operatorName, List<OperatorAccount> items, String nextBeforeId) {
            this.operatorName = operatorName;
            this.items = items;
            this.nextBeforeId = nextBeforeId;
        }
    }
}
