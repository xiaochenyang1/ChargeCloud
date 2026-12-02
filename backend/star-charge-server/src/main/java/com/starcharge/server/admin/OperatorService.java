package com.starcharge.server.admin;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OperatorService {
    private static final String MANAGED = " FROM operator_tenant t JOIN sys_admin_role g ON g.tenant_id=t.id " +
            "JOIN sys_role r ON r.id=g.role_id JOIN sys_admin a ON a.id=g.admin_id " +
            "WHERE a.id=? AND a.enabled=TRUE AND t.enabled=TRUE AND r.role_code='OPERATOR_ADMIN'";
    private static final String PLATFORM = "SELECT p.admin_id FROM sys_platform_admin p " +
            "JOIN sys_admin a ON a.id=p.admin_id WHERE p.admin_id=? AND a.enabled=TRUE";
    private final JdbcTemplate db;
    private final BCryptPasswordEncoder passwords;

    public OperatorService(JdbcTemplate db, BCryptPasswordEncoder passwords) {
        this.db = db;
        this.passwords = passwords;
    }

    @Transactional
    public void bootstrap(String username, String password) {
        db.queryForObject("SELECT id FROM sys_role WHERE role_code='PLATFORM_ADMIN' FOR UPDATE", Long.class);
        if (db.queryForObject("SELECT COUNT(*) FROM sys_platform_admin", Integer.class) > 0) {
            return;
        }
        if (username == null || !username.matches("[A-Za-z0-9_.-]{1,64}")) {
            throw new IllegalArgumentException("请配置有效的平台初始化账号");
        }
        long admin = createAccount(username, password);
        db.update("INSERT INTO sys_platform_admin (admin_id) VALUES (?)", admin);
    }

    public Access access(long actor) {
        List<Operator> operators = db.query("SELECT t.id,t.tenant_code,t.name" + MANAGED + " ORDER BY t.id",
                (rs, n) -> new Operator(rs.getString(1), rs.getString(2), rs.getString(3)), actor);
        return new Access(!db.queryForList(PLATFORM, Long.class, actor).isEmpty(), operators);
    }

    @Transactional
    public Operator onboard(long actor, OperatorController.Onboarding request) {
        if (db.queryForList(PLATFORM + " FOR UPDATE", Long.class, actor).isEmpty()) {
            throw new AdminProblem(HttpStatus.FORBIDDEN, "PLATFORM_REQUIRED", "此操作需要平台管理员授权");
        }
        String name = request.name.trim();
        db.update("INSERT INTO operator_tenant (tenant_code,name) VALUES (?,?)", request.tenantCode, name);
        long tenant = db.queryForObject("SELECT id FROM operator_tenant WHERE tenant_code=?", Long.class, request.tenantCode);
        long admin = createMember(tenant, request.username, request.password, "OPERATOR_ADMIN");
        audit(actor, tenant, null, "OPERATOR_ONBOARD", admin, request.reason.trim());
        return new Operator(String.valueOf(tenant), request.tenantCode, name);
    }

    String requireOperator(long actor, long tenant) {
        return managedName(actor, tenant, true);
    }

    String managedName(long actor, long tenant, boolean lock) {
        return db
                .queryForList(
                        "SELECT t.name" + MANAGED + " AND t.id=?" + (lock ? " FOR UPDATE" : ""),
                        String.class,
                        actor,
                        tenant)
                .stream()
                .findFirst()
                .orElseThrow(AdminProblem::notFound);
    }

    private long createAccount(String username, String password) {
        db.update("INSERT INTO sys_admin (username,password_hash) VALUES (?,?)", username, encodePassword(password));
        return db.queryForObject("SELECT id FROM sys_admin WHERE username=?", Long.class, username);
    }

    String encodePassword(String password) {
        if (password == null || password.trim().isEmpty() || password.length() < 8 ||
                password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new AdminProblem(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "密码至少 8 个字符，UTF-8 长度最多 72 字节");
        }
        return passwords.encode(password);
    }

    long createMember(long tenant, String username, String password, String role) {
        long id = createAccount(username, password);
        db.update("INSERT INTO sys_admin_tenant (admin_id,tenant_id) VALUES (?,?)", id, tenant);
        db.update("INSERT INTO sys_admin_role (admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code=?",
                id, tenant, role);
        return id;
    }

    void audit(long actor, long tenant, Long station, String operation, Long targetAdmin, String reason) {
        db.update("INSERT INTO sys_operation_log (admin_id,tenant_id,station_id,operation,target_admin_id,reason) " +
                "VALUES (?,?,?,?,?,?)", actor, tenant, station, operation, targetAdmin, reason);
    }

    public static class Operator {
        public final String id, tenantCode, name;
        Operator(String id, String code, String name) { this.id = id; this.tenantCode = code; this.name = name; }
    }

    public static class Access {
        public final boolean platformAdmin;
        public final List<Operator> managedOperators;
        Access(boolean platform, List<Operator> operators) { platformAdmin = platform; managedOperators = operators; }
    }
}
