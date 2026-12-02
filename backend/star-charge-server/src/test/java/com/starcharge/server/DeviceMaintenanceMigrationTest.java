package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.List;
import java.util.Map;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class DeviceMaintenanceMigrationTest {
    @Test
    void upgradesExistingEquipmentWithMaintenanceOffAndKeepsOldChecksums() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("maintenance.migration.url", "jdbc:h2:mem:maintenanceUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("maintenance.migration.user", "sa"), System.getProperty("maintenance.migration.password", ""));
        Flyway.configure().dataSource(source).target("36").load().migrate();
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_equipment.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        JdbcTemplate db = new JdbcTemplate(source);
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        String devices = "SELECT id,device_code,connection_status FROM charge_device ORDER BY id";
        String guns = "SELECT id,device_id,qr_token FROM charge_gun ORDER BY id";
        List<Map<String, Object>> oldMigrations = db.queryForList(checksums);
        List<Map<String, Object>> oldDevices = db.queryForList(devices);
        List<Map<String, Object>> oldGuns = db.queryForList(guns);
        Flyway upgrade = Flyway.configure().dataSource(source).target("37").load();
        assertEquals(1, upgrade.migrate().migrationsExecuted);
        assertEquals(oldMigrations, db.queryForList(checksums).subList(0, oldMigrations.size()));
        assertEquals(oldDevices, db.queryForList(devices));
        assertEquals(oldGuns, db.queryForList(guns));
        assertFalse(db.queryForObject("SELECT maintenance_enabled FROM charge_device WHERE device_code='DEMO_A-PILE-01'", Boolean.class));
        assertEquals(0, upgrade.migrate().migrationsExecuted);
    }
}
