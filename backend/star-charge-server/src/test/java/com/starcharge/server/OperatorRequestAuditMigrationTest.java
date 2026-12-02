package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class OperatorRequestAuditMigrationTest {
    @Test
    void startsWithAnEmptyRequestLogAndPreservesExistingAuditHistory() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("request.audit.migration.url", "jdbc:h2:mem:requestAuditUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("request.audit.migration.user", "sa"), System.getProperty("request.audit.migration.password", ""));
        Flyway.configure().dataSource(source).target("35").load().migrate();
        JdbcTemplate db = new JdbcTemplate(source);
        db.update("INSERT INTO sys_login_log (username,success,admin_id,tenant_id) VALUES(?,?,?,?)", "legacy_admin", true, 7, 21);
        db.update("INSERT INTO sys_operation_log (admin_id,tenant_id,operation) VALUES(?,?,?)", 7, 21, "STATION_EDIT");
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        List<Map<String, Object>> previous = db.queryForList(checksums);
        List<Map<String, Object>> logins = db.queryForList("SELECT * FROM sys_login_log");
        List<Map<String, Object>> operations = db.queryForList("SELECT * FROM sys_operation_log");
        Flyway upgrade = Flyway.configure().dataSource(source).target("36").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        assertEquals(previous, db.queryForList(checksums).subList(0, previous.size()));
        assertEquals(logins, db.queryForList("SELECT * FROM sys_login_log"));
        assertEquals(operations, db.queryForList("SELECT * FROM sys_operation_log"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM sys_admin_request_log", Integer.class));
        assertEquals(0, upgrade.migrate().migrationsExecuted);
    }
}
