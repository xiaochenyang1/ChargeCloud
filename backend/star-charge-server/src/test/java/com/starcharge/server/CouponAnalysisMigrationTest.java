package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

class CouponAnalysisMigrationTest {
    @Test
    void addsReportIndexesWithoutChangingHistoricalCouponsBillsOrChecksums() {
        DriverManagerDataSource source = new DriverManagerDataSource(
                System.getProperty("coupon.migration.url", "jdbc:h2:mem:couponUpgrade;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"),
                System.getProperty("coupon.migration.user", "sa"),
                System.getProperty("coupon.migration.password", ""));
        Flyway.configure().dataSource(source).target("31").load().migrate();
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_equipment.sql"), new ClassPathResource("fixtures/demo_admin.sql"),
                new ClassPathResource("finance_fixture.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);

        JdbcTemplate db = new JdbcTemplate(source);
        assertEquals(1, db.update("INSERT INTO charge_owner_coupon(coupon_no,station_id,owner_id,source_order,issued_by,request_id,"
                + "name,amount,minimum_amount,issued_ms,expires_ms,used_order,used_ms)"
                + " SELECT 'aaaaaaaa-0000-0000-0000-000000000001',o.station_id,o.owner_id,o.order_no,a.id,"
                + " 'aaaaaaaa-0000-0000-0000-000000000002','历史券',1,0,1,2000000000000,o.order_no,b.created_ms"
                + " FROM charge_order o JOIN charge_bill b ON b.order_no=o.order_no CROSS JOIN sys_admin a WHERE a.username='demo_admin_a'"));
        String coupon = "SELECT * FROM charge_owner_coupon ORDER BY id";
        String bill = "SELECT * FROM charge_bill ORDER BY order_no";
        String history = "SELECT version,checksum FROM `flyway_schema_history` WHERE version IS NOT NULL ORDER BY installed_rank LIMIT 31";
        Object previousCoupon = db.queryForList(coupon), previousBill = db.queryForList(bill), previousHistory = db.queryForList(history);

        Flyway toV32 = Flyway.configure().dataSource(source).target("32").load();
        assertEquals(1, toV32.migrate().migrationsExecuted);
        toV32.validate();
        assertEquals(previousCoupon, db.queryForList(coupon));
        assertEquals(previousBill, db.queryForList(bill));
        assertEquals(previousHistory, db.queryForList(history));
        assertEquals(0, toV32.migrate().migrationsExecuted);
    }
}
