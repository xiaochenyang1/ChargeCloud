package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class OperatorLoginAuditMigrationTest {
    @Test
    void upgradesWithoutAssigningHistoryOrBreakingTheOldWriter() throws Exception {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("login.audit.migration.url", "jdbc:h2:mem:loginAuditUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("login.audit.migration.user", "sa"), System.getProperty("login.audit.migration.password", ""));
        Flyway.configure().dataSource(source).target("34").load().migrate();
        JdbcTemplate db = new JdbcTemplate(source);
        db.update("INSERT INTO sys_login_log(username,success,create_time) VALUES(?,?,?)", "legacy_admin", false,
                LocalDateTime.of(2024, 2, 29, 23, 59, 59));
        String history = "SELECT id,username,success,create_time FROM sys_login_log";
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        List<Map<String, Object>> previous = db.queryForList(history), previousChecksums = db.queryForList(checksums);
        Flyway upgrade = Flyway.configure().dataSource(source).target("35").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        assertEquals(previous, db.queryForList(history));
        assertEquals(previousChecksums, db.queryForList(checksums).subList(0, previousChecksums.size()));
        db.update("INSERT INTO sys_login_log(username,success) VALUES(?,?)", "old_writer", true);
        assertEquals(2, db.queryForObject("SELECT COUNT(*) FROM sys_login_log WHERE admin_id IS NULL AND tenant_id IS NULL", Integer.class));
        DataAccessException missingAccount = assertThrows(DataAccessException.class, () -> db.update(
                "INSERT INTO sys_login_log(username,success,tenant_id) VALUES(?,?,?)", "incomplete", true, 1));
        assertTrue(missingAccount.getMostSpecificCause().getMessage().toLowerCase(Locale.ROOT).contains("ck_login_log_tenant_account"));
        List<String> columns = new ArrayList<>();
        try (Connection connection = source.getConnection();
                ResultSet indexes = connection.getMetaData().getIndexInfo(connection.getCatalog(), null, "sys_login_log", false, false)) {
            while (indexes.next()) {
                if ("idx_login_log_tenant_time".equalsIgnoreCase(indexes.getString("INDEX_NAME"))) columns.add(indexes.getString("COLUMN_NAME"));
            }
        }
        assertEquals(Arrays.asList("tenant_id", "create_time"), columns);
        assertEquals(0, upgrade.migrate().migrationsExecuted);
    }
}
