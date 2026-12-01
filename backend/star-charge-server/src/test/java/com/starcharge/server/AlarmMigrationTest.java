package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class AlarmMigrationTest {
    @Test
    void upgradesV28WithoutChangingAlarmIdsHistoryOrChecksums() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("alarm.migration.url", "jdbc:h2:mem:alarmUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("alarm.migration.user", "sa"),
                System.getProperty("alarm.migration.password", ""));
        Flyway.configure().dataSource(source).target("28").load().migrate();
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(
                new ClassPathResource("fixtures/demo.sql"), new ClassPathResource("fixtures/demo_equipment.sql"),
                new ClassPathResource("fixtures/demo_admin.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);

        JdbcTemplate db = new JdbcTemplate(source);
        long device = db.queryForObject("SELECT id FROM charge_device WHERE device_code='DEMO_A-PILE-01'", Long.class);
        db.update("INSERT INTO device_alarm(id,device_id,gun_no,kind,source,state,opened_ms,recovered_ms,active_slot)"
                + " VALUES(41,?,'','OFFLINE','HEARTBEAT_TIMEOUT','CLOSED',1000,1500,NULL),"
                + " (42,?,'01','GUN_FAULT','DEVICE_REPORT','OPEN',2000,NULL,1)", device, device);
        db.update("INSERT INTO device_alarm_record(id,alarm_id,admin_id,action,note,recorded_ms)"
                + " SELECT 51,41,id,'CLOSE','已确认',1600 FROM sys_admin WHERE username='demo_admin_a'");
        String alarms = "SELECT id,device_id,gun_no,kind,source,state,opened_ms,recovered_ms,active_slot FROM device_alarm ORDER BY id";
        String records = "SELECT * FROM device_alarm_record ORDER BY id";
        String checksums = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank";
        Object oldAlarms = db.queryForList(alarms), oldRecords = db.queryForList(records), oldChecksums = db.queryForList(checksums);

        assertEquals(1, Flyway.configure().dataSource(source).target("29").load().migrate().migrationsExecuted);
        Object alarmChecksums = db.queryForList(checksums);
        assertEquals(1, Flyway.configure().dataSource(source).target("30").load().migrate().migrationsExecuted);
        assertEquals(oldAlarms, db.queryForList(alarms));
        assertEquals(oldRecords, db.queryForList(records));
        assertEquals(oldChecksums, db.queryForList(checksums + " LIMIT 28"));
        assertEquals(alarmChecksums, db.queryForList(checksums + " LIMIT 29"));
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM station_fault_ticket", Integer.class).intValue());
        assertEquals(1, db.update("INSERT INTO station_fault_ticket(station_id,alarm_id,state,revision,created_ms,updated_ms)"
                        + " SELECT station_id,41,'OPEN',1,3000,3000 FROM charge_device WHERE id=?", device));

        db.update("INSERT INTO device_alarm(device_id,gun_no,kind,source,opened_ms)"
                + " VALUES(?,'','OFFLINE','DEVICE_REPORT',2600)", device);
        long newAlarm = db.queryForObject("SELECT MAX(id) FROM device_alarm", Long.class);
        assertTrue(newAlarm > 42);
        db.update("INSERT INTO device_alarm_record(alarm_id,admin_id,action,note,recorded_ms)"
                + " SELECT ?,id,'PROCESS','新记录',2800 FROM sys_admin WHERE username='demo_admin_a'", newAlarm);
        assertTrue(db.queryForObject("SELECT MAX(id) FROM device_alarm_record", Long.class) > 51);
        Object checksumsAtV30 = db.queryForList(checksums);
        Object ticketsAtV30 = db.queryForList("SELECT * FROM station_fault_ticket ORDER BY id");
        Object alarmsAtV30 = db.queryForList(alarms);
        Object recordsAtV30 = db.queryForList(records);
        Flyway toV31 = Flyway.configure().dataSource(source).target("31").load();
        assertEquals(1, toV31.migrate().migrationsExecuted);
        toV31.validate();
        assertEquals(checksumsAtV30, db.queryForList(checksums + " LIMIT 30"));
        assertEquals(ticketsAtV30, db.queryForList("SELECT * FROM station_fault_ticket ORDER BY id"));
        assertEquals(alarmsAtV30, db.queryForList(alarms));
        assertEquals(recordsAtV30, db.queryForList(records));
        assertEquals(0, toV31.migrate().migrationsExecuted);
    }
}
