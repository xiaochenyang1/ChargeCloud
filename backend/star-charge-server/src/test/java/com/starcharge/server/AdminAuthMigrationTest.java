package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class AdminAuthMigrationTest {
    @Test
    void preservesExistingCredentialsLocksAndMigrationChecksums() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("admin.auth.migration.url", "jdbc:h2:mem:adminAuthUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("admin.auth.migration.user", "sa"), System.getProperty("admin.auth.migration.password", ""));
        Flyway.configure().dataSource(source).target("32").load().migrate();
        JdbcTemplate db = new JdbcTemplate(source);
        db.update("INSERT INTO sys_admin(username,password_hash,enabled,failed_attempts,locked_until)"
                + " VALUES('historical_admin','historical-hash',FALSE,5,?)", java.sql.Timestamp.valueOf("2026-11-01 10:00:00"));
        String account = "SELECT id,username,password_hash,enabled,failed_attempts,locked_until FROM sys_admin";
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        List<Map<String, Object>> before = db.queryForList(account), oldChecksums = db.queryForList(checksums);
        Flyway upgrade = Flyway.configure().dataSource(source).target("33").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        assertEquals(before, db.queryForList(account));
        assertEquals(oldChecksums, db.queryForList(checksums).subList(0, oldChecksums.size()));
        assertEquals(0L, db.queryForObject("SELECT auth_version FROM sys_admin", Long.class));
        assertEquals(0, upgrade.migrate().migrationsExecuted);
    }
}
