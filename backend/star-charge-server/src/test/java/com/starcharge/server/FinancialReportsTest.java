package com.starcharge.server;

import static com.starcharge.server.DailyReconciliationTest.*;

import static org.junit.jupiter.api.Assertions.*;

import com.starcharge.server.admin.*;
import com.starcharge.server.admin.FinancialReports.FinancialReport;
import com.starcharge.server.payment.MembershipPurchases;

import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.time.*;

import javax.sql.DataSource;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:financialReports;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@Transactional
class FinancialReportsTest {
    @Autowired FinancialReports reports;
    @Autowired MembershipPurchases purchases;
    @Autowired DailyReconciliation reconciliation;
    @Autowired StationManagementService managers;
    @Autowired JdbcTemplate db;
    long tenant, admin, station;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        for (String script :
                new String[] {
                    "fixtures/demo.sql",
                    "fixtures/demo_equipment.sql",
                    "fixtures/demo_admin.sql",
                    "finance_fixture.sql"
                }) {
            fixtures.addScript(new ClassPathResource(script));
        }
        fixtures.execute(source);
    }

    @BeforeEach
    void ids() {
        tenant = id("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        admin = id("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        station =
                id(
                        "SELECT id FROM charge_station WHERE tenant_id=? AND station_code='S01'",
                        tenant);
    }

    long id(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    FinancialReport report(String period) {
        return reports.report(admin, tenant, period, null);
    }

    @Test
    void monthTracksCoverageLatestEvidenceAndReviewedDifferences() {
        assertNull(report("2026-11").total.channel);
        reconciliation.importFile(
                admin, tenant, DAY, 0, file(paid() + line("退款", PAYMENT, FIRST, "-2")));
        DailyReconciliation.Report ledger =
                reconciliation.report(admin, tenant, DAY, null, true, 1, 10);
        ReconciliationController.Decision note = new ReconciliationController.Decision();
        note.kind = "REFUND";
        note.number = SECOND;
        note.evidenceHash = ledger.items.get(0).evidenceHash;
        note.note = "待渠道补录";
        reconciliation.review(admin, tenant, DAY, note);
        reconciliation.importFile(admin, tenant, DAY.plusDays(1), 0, file(""));
        FinancialReport month = report("2026-11"), daily = report(DAY.toString());
        assertEquals(30, month.days.size());
        assertEquals(2, month.coveredDays);
        assertNull(month.days.get(8).channel);
        assertEquals(0, month.days.get(10).channel.payments);
        assertEquals(1, month.total.local.payments);
        assertEquals(2, month.total.local.refunds);
        assertEquals("0.00", month.total.local.getNet().toPlainString());
        assertEquals("3.46", month.total.channel.getNet().toPlainString());
        assertEquals(daily.total.channel.getNet(), month.days.get(9).channel.getNet());
        assertEquals(ledger.differences, month.total.differences);
        assertEquals(0, month.total.openDifferences);
        reconciliation.importFile(
                admin,
                tenant,
                DAY,
                1,
                file(
                        paid()
                                + line("退款", PAYMENT, FIRST, "-2")
                                + line("退款", PAYMENT, SECOND, "-3.46")));
        assertEquals(0, report("2026-11").total.differences);
        assertEquals(2, report(DAY.toString()).days.get(0).revision);
    }

    @Test
    void appliesBeijingLeapMonthBoundaryAndChannelDayOnce() {
        LocalDate march = LocalDate.parse("2024-03-01");
        long boundary = march.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
        db.update("UPDATE payment_record SET recorded_ms=? WHERE payment_no=?", boundary, PAYMENT);
        db.update("UPDATE refund_record SET channel_ms=? WHERE refund_no=?", boundary - 1, FIRST);
        assertEquals(29, report("2024-02").days.size());
        assertEquals("-2.00", report("2024-02").total.local.getNet().toPlainString());
        assertEquals("5.46", report("2024-03").total.local.getNet().toPlainString());
        reconciliation.importFile(
                admin,
                tenant,
                march.minusDays(1),
                0,
                file(paid().replace(DAY.toString(), "2024-02-29")));
        assertEquals("3.46", report("2024-02").days.get(28).local.getNet().toPlainString());
        assertEquals(0, report("2024-03").total.local.payments);
        assertThrows(AdminProblem.class, () -> report("2025-02-29"));
        assertThrows(AdminProblem.class, () -> report("2024-13"));
    }

    @Test
    void exportKeepsFullPrecisionAndMissingDaysBlank() throws Exception {
        String large = "12345678901234567890.17";
        reconciliation.importFile(
                admin,
                tenant,
                DAY,
                0,
                file(line("交易", "unassigned", "", large).replace("2026111001", "99001")));
        for (int i = 0; i < 2; i++) {
            byte[] xlsx = reports.export(admin, tenant, "2026-11", null);
            try (Workbook book = WorkbookFactory.create(new ByteArrayInputStream(xlsx))) {
                assertEquals(2, book.getNumberOfSheets());
                Sheet detail = book.getSheet("每日明细");
                assertEquals(30, detail.getLastRowNum());
                assertNull(detail.getRow(1).getCell(8, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL));
                assertEquals(large, detail.getRow(10).getCell(8).getStringCellValue());
                assertEquals(5.46, detail.getRow(11).getCell(3).getNumericCellValue(), 0.0001);
                assertEquals(
                        "#,##0.00",
                        detail.getRow(11).getCell(3).getCellStyle().getDataFormatString());
            }
        }
        assertEquals(
                2,
                id(
                        "SELECT COUNT(*) FROM sys_operation_log WHERE"
                            + " operation='FINANCE_REPORT_EXPORT' AND admin_id=? AND tenant_id=?"
                            + " AND reason='2026-11'",
                        admin,
                        tenant));
    }

    @Test
    void queriesAndFilesUseSameStationAndTenantGrants() throws Exception {
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "reports_manager";
        credentials.password = "Reports-Local-2026";
        managers.createManager(admin, station, credentials);
        long manager = id("SELECT id FROM sys_admin WHERE username=?", credentials.username);
        long foreignTenant = id("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'"),
                outsider = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        long otherStation =
                id(
                        "SELECT id FROM charge_station WHERE tenant_id=? AND station_code='DRAFT'",
                        tenant);
        reconciliation.importFile(
                admin,
                tenant,
                DAY,
                0,
                file(paid() + line("交易", "unknown", "", "7.00").replace("2026111001", "99002")));
        assertEquals("12.46", report("2026-11").total.channel.paid.toPlainString());
        assertEquals(
                "5.46",
                reports.report(manager, tenant, "2026-11", station)
                        .total
                        .channel
                        .paid
                        .toPlainString());
        for (Long forbidden : new Long[] {null, otherStation}) {
            assertThrows(
                    AdminProblem.class,
                    () -> reports.report(manager, tenant, "2026-11", forbidden));
            assertThrows(
                    AdminProblem.class,
                    () -> reports.export(manager, tenant, "2026-11", forbidden));
        }
        assertThrows(AdminProblem.class, () -> reports.export(outsider, tenant, "2026-11", null));
        assertThrows(
                AdminProblem.class, () -> reports.report(admin, foreignTenant, "2026-11", station));
        assertNull(reports.report(outsider, foreignTenant, "2026-11", null).total.channel);
        try (Workbook book =
                WorkbookFactory.create(
                        new ByteArrayInputStream(
                                reports.export(manager, tenant, DAY.toString(), station)))) {
            assertEquals(
                    5.46, book.getSheet("每日明细").getRow(1).getCell(8).getNumericCellValue(), 0.0001);
        }
        assertEquals(
                1,
                id(
                        "SELECT COUNT(*) FROM sys_operation_log WHERE"
                            + " operation='FINANCE_REPORT_EXPORT' AND station_id=? AND admin_id=?",
                        station,
                        manager));
    }

    @Test
    @Sql("classpath:membership_finance_fixture.sql")
    void operatorMonthlyDailyAndWorkbookIncludeMembershipOnce() throws Exception {
        reconciliation.importFile(
                admin, tenant, DAY, 0, file(paid() + memberLine(MEMBER, "20261110991", "19.90")));
        for (String period : new String[] {DAY.toString(), "2026-11"}) {
            FinancialReport report = report(period);
            assertEquals(1, report.total.local.membershipPayments);
            assertEquals(1, report.total.channel.membershipPayments);
            assertEquals("25.36", report.total.local.paid.toPlainString());
            assertEquals("19.90", report.total.local.getNet().toPlainString());
            assertEquals("19.90", report.total.channel.membershipPaid.toPlainString());
            try (Workbook book =
                    WorkbookFactory.create(
                            new ByteArrayInputStream(
                                    reports.export(admin, tenant, period, null)))) {
                Row day = book.getSheet("每日明细").getRow(period.length() == 7 ? 10 : 1);
                assertEquals(1, day.getCell(14).getNumericCellValue());
                assertEquals(19.90, day.getCell(17).getNumericCellValue(), 0.0001);
            }
        }
        try (Workbook book =
                WorkbookFactory.create(
                        new ByteArrayInputStream(
                                reports.export(admin, tenant, "2026-11", station)))) {
            assertEquals(14, book.getSheet("每日明细").getRow(0).getLastCellNum());
            assertEquals(
                    5.46,
                    book.getSheet("每日明细").getRow(10).getCell(8).getNumericCellValue(),
                    0.0001);
        }
    }

    @Test
    @Sql("classpath:membership_finance_fixture.sql")
    void financialPurchaseDetailChecksScopeAndUsesPurchasedTerms() {
        MembershipPurchases.MemberPurchase p = purchases.operatorDetail(admin, tenant, MEMBER);
        assertEquals("19.90", p.price.toPlainString());
        assertEquals("购买时的权益", p.benefits);
        assertThrows(
                AdminProblem.class, () -> purchases.operatorDetail(admin, tenant, FOREIGN_MEMBER));
        long other = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        assertThrows(AdminProblem.class, () -> purchases.operatorDetail(other, tenant, MEMBER));
        OperatorController.Credentials c = new OperatorController.Credentials();
        c.username = "member_finance_station";
        c.password = "StationTests-2026";
        managers.createManager(admin, station, c);
        long manager = id("SELECT id FROM sys_admin WHERE username=?", c.username);
        assertThrows(AdminProblem.class, () -> purchases.operatorDetail(manager, tenant, MEMBER));
    }
}
