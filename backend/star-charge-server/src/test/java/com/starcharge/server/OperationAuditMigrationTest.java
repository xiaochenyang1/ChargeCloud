package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.Arrays;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class OperationAuditMigrationTest {
    @Test
    void addsTenantTimeIndexWithoutRewritingHistoricalAudit() throws Exception {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("operation.audit.migration.url", "jdbc:h2:mem:auditUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("operation.audit.migration.user", "sa"), System.getProperty("operation.audit.migration.password", ""));
        Flyway.configure().dataSource(source).target("33").load().migrate();
        JdbcTemplate db = new JdbcTemplate(source);
        db.update("INSERT INTO sys_operation_log(admin_id,tenant_id,station_id,operation,reason,create_time) VALUES(?,?,?,?,?,?)",
                7, 21, 12, "STATION_EDIT", "历史操作", LocalDateTime.of(2024, 2, 29, 23, 59, 59));
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        List<Map<String, Object>> before = db.queryForList("SELECT * FROM sys_operation_log"), oldChecksums = db.queryForList(checksums);
        Flyway upgrade = Flyway.configure().dataSource(source).target("34").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        assertEquals(before, db.queryForList("SELECT * FROM sys_operation_log"));
        assertEquals(oldChecksums, db.queryForList(checksums).subList(0, oldChecksums.size()));
        List<String> columns = new ArrayList<>();
        try (Connection connection = source.getConnection();
                ResultSet indexes = connection.getMetaData().getIndexInfo(connection.getCatalog(), null, "sys_operation_log", false, false)) {
            while (indexes.next()) {
                if ("idx_operation_log_tenant_time".equalsIgnoreCase(indexes.getString("INDEX_NAME"))) {
                    assertTrue(indexes.getShort("ORDINAL_POSITION") == columns.size() + 1);
                    columns.add(indexes.getString("COLUMN_NAME"));
                }
            }
        }
        assertEquals(Arrays.asList("tenant_id", "create_time"), columns);
        assertEquals(0, upgrade.migrate().migrationsExecuted);
    }
}
