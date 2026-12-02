package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class OwnerMessageMigrationTest {
    @Test
    void upgradesV37WithoutChangingHistoricalPaymentsOrBackfillingReads() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("messages.migration.url", "jdbc:h2:mem:messagesUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("messages.migration.user", "sa"), System.getProperty("messages.migration.password", ""));
        Flyway.configure().dataSource(source).target("37").load().migrate();
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_equipment.sql"), new ClassPathResource("finance_fixture.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        JdbcTemplate db = new JdbcTemplate(source);
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        String payments = "SELECT payment_no,amount,recorded_ms FROM payment_record ORDER BY payment_no";
        List<Map<String, Object>> oldMigrations = db.queryForList(checksums);
        List<Map<String, Object>> oldPayments = db.queryForList(payments);
        Flyway upgrade = Flyway.configure().dataSource(source).target("38").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        assertEquals(oldMigrations, db.queryForList(checksums).subList(0, oldMigrations.size()));
        assertEquals(38, db.queryForList(checksums).size());
        assertEquals(oldPayments, db.queryForList(payments));
        assertEquals(0L, db.queryForObject("SELECT COUNT(*) FROM owner_message_read", Long.class).longValue());
        assertEquals(0, upgrade.migrate().migrationsExecuted);
    }
}
