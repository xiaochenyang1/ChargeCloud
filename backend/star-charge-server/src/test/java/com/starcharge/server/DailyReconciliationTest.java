package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;

import com.starcharge.server.admin.*;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.Charset;
import java.time.*;

import javax.sql.DataSource;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:finance;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Transactional
class DailyReconciliationTest {
    static final String HEADER = "# 交易明细\n支付宝交易号,商户订单号,业务类型,订单金额（元）,退款批次号/请求号,完成时间,商品名称,交易状态\n";
    static final String PAYMENT = "11111111111111111111111111111111",
            FIRST = "22222222222222222222222222222222",
            SECOND = "33333333333333333333333333333333";
    static final String MEMBER = "Maaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            FOREIGN_MEMBER = "Mbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            PENDING_MEMBER = "Mcccccccccccccccccccccccccccccccc";

    static String memberLine(String no, String trade, String amount) {
        return line("交易", no, "", amount).replace("2026111001", trade);
    }

    static final LocalDate DAY = LocalDate.parse("2026-11-10");
    @Autowired DailyReconciliation finance;
    @Autowired JdbcTemplate db;
    long tenant, admin, station;

    @BeforeAll
    void seed(@Autowired DataSource source) {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        for (String script :
                new String[] {
                    "fixtures/demo.sql",
                    "fixtures/demo_equipment.sql",
                    "fixtures/demo_admin.sql",
                    "finance_fixture.sql"
                }) fixtures.addScript(new ClassPathResource(script));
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

    static String line(String type, String payment, String refund, String amount) {
        return "2026111001,"
                + payment
                + "\t,"
                + type
                + ","
                + amount
                + ","
                + refund
                + ",2026-11-10 23:59:30,\"充电,服务\","
                + ("交易".equals(type) ? "交易成功" : "退款成功")
                + "\n";
    }

    static String paid() {
        return line("交易", PAYMENT, "", "5.46");
    }

    static MockMultipartFile file(String rows) {
        return new MockMultipartFile(
                "file",
                "日账单.csv",
                "text/csv",
                (HEADER + rows + "# 明细结束\n").getBytes(Charset.forName("GB18030")));
    }

    DailyReconciliation.Report report(LocalDate day) {
        return finance.report(admin, tenant, day, null, false, 1, 30);
    }

    @Test
    void matchesPartialRefundsAndMovesLegacyPaymentToChannelDay() {
        assertEquals(1, report(DAY.plusDays(1)).total);
        MockMultipartFile csv =
                file(
                        paid()
                                + line("退款", PAYMENT, FIRST, "-2")
                                + line("退款", PAYMENT, SECOND, "-3.46"));
        assertEquals(1, finance.importFile(admin, tenant, DAY, 0, csv));
        assertEquals(1, finance.importFile(admin, tenant, DAY, 0, csv));
        DailyReconciliation.Report report = report(DAY);
        assertEquals(0, report.differences);
        assertEquals(3, report.total);
        assertEquals("5.46", report.local.paid.toPlainString());
        assertEquals("5.46", report.channel.refunded.toPlainString());
        assertEquals("0.00", report.channel.getNet().toPlainString());
        assertEquals(0, report(DAY.plusDays(1)).total);
    }

    @Test
    void channelTimeAndUnknownStatementsAreDistinct() {
        assertEquals(0, report(DAY).revision);
        assertEquals(0, report(DAY).differences);
        assertEquals(2, report(DAY).total);
        db.update(
                "UPDATE payment_record SET channel_ms=? WHERE payment_no=?",
                DAY.atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(),
                PAYMENT);
        finance.importFile(admin, tenant, DAY, 0, file(""));
        assertEquals(3, report(DAY).openDifferences);
        assertEquals(0, report(DAY.plusDays(1)).total);
    }

    @Test
    void keepsReviewedEvidenceWhenAReplacementChangesTheDifference() {
        String bad = paid().replace("5.46", "5.45");
        finance.importFile(admin, tenant, DAY, 0, file(bad));
        DailyReconciliation.Entry e = report(DAY).items.get(0);
        assertTrue(e.reason.contains("金额"));
        ReconciliationController.Decision d = new ReconciliationController.Decision();
        d.kind = e.kind;
        d.number = e.number;
        d.evidenceHash = e.evidenceHash;
        d.note = "已向渠道核实";
        finance.review(admin, tenant, DAY, d);
        finance.review(admin, tenant, DAY, d);
        assertEquals(2, report(DAY).openDifferences);
        finance.importFile(
                admin,
                tenant,
                DAY,
                1,
                file(paid().replace("交易成功", "交易关闭").replace("2026111001", "2026111999")));
        e = report(DAY).items.get(0);
        assertNull(e.reviewNote);
        assertTrue(e.reason.contains("状态"));
        assertTrue(e.reason.contains("去向"));
        assertEquals("0.00", report(DAY).channel.paid.toPlainString());
        assertEquals(
                "5.45",
                finance.history(admin, tenant, DAY, 1, 10)
                        .get(0)
                        .evidence
                        .channelAmount
                        .toPlainString());
        assertThrows(AdminProblem.class, () -> finance.review(admin, tenant, DAY, d));
    }

    @Test
    void stationScopeHidesUnassignedChannelTransactions() {
        String unknown = line("交易", "unknown", "", "2.17").replace("2026111001", "1010");
        finance.importFile(admin, tenant, DAY, 0, file(unknown));
        assertEquals(3, report(DAY).differences);
        assertEquals(2, finance.report(admin, tenant, DAY, station, true, 1, 1).total);
        long outsider = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        assertThrows(
                AdminProblem.class,
                () -> finance.report(outsider, tenant, DAY, station, false, 1, 30));
    }

    @Test
    void conflictingStationReferencesAreVisibleOnlyAtOperatorScope() {
        long second =
                id(
                        "SELECT id FROM charge_station WHERE tenant_id=? AND station_code='DRAFT'",
                        tenant);
        String otherOrder = java.util.UUID.randomUUID().toString(),
                otherPayment = "44444444444444444444444444444444";
        db.update(
                "INSERT INTO"
                    + " charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)"
                    + " SELECT ?,owner_id,?,"
                    + " ?,tenant_id,device_id,gun_id,'第二站',device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms"
                    + " FROM charge_order WHERE order_no=(SELECT order_no FROM payment_record WHERE"
                    + " payment_no=?)",
                otherOrder,
                java.util.UUID.randomUUID().toString(),
                second,
                PAYMENT);
        db.update(
                "INSERT INTO"
                    + " charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)"
                    + " VALUES(?,?,1,1,1,0,0,0,1)",
                otherOrder,
                java.util.UUID.randomUUID().toString());
        db.update(
                "INSERT INTO"
                    + " payment_order(payment_no,order_no,tenant_id,app_id,seller_id,amount,state,created_ms,expires_ms,next_check_ms)"
                    + " VALUES(?,?,?,'1','2',1,'PAID',1,1,0)",
                otherPayment,
                otherOrder,
                tenant);
        db.update(
                "INSERT INTO"
                    + " payment_record(payment_no,tenant_id,order_no,trade_no,amount,recorded_ms)"
                    + " VALUES(?,?,?,'20269990',1,1)",
                otherPayment,
                tenant,
                otherOrder);
        finance.importFile(
                admin,
                tenant,
                DAY,
                0,
                file(
                        paid().replace("2026111001", "20269990")
                                + line("退款", otherPayment, FIRST, "-2.00")));
        assertEquals("5.46", report(DAY).channel.paid.toPlainString());
        assertEquals("2.00", report(DAY).channel.refunded.toPlainString());
        for (long scope : new long[] {station, second}) {
            DailyReconciliation.Report scoped =
                    finance.report(admin, tenant, DAY, scope, false, 1, 30);
            assertTrue(
                    scoped.items.stream()
                            .allMatch(e -> e.channelTradeNo == null && e.channelPaymentNo == null));
            assertEquals("0.00", scoped.channel.paid.toPlainString());
            assertEquals("0.00", scoped.channel.refunded.toPlainString());
        }
    }

    @Test
    void rejectsMalformedBillsAndStaleReplacements() {
        finance.importFile(admin, tenant, DAY, 0, file(paid()));
        assertThrows(AdminProblem.class, () -> finance.importFile(admin, tenant, DAY, 0, file("")));
        assertThrows(
                AdminProblem.class,
                () -> finance.importFile(admin, tenant, DAY, 1, file(paid() + paid())));
        assertThrows(
                AdminProblem.class,
                () ->
                        finance.importFile(
                                admin, tenant, DAY, 1, file(paid().replace("11-10", "11-11"))));
        assertThrows(
                AdminProblem.class,
                () ->
                        finance.importFile(
                                admin, tenant, DAY, 1, file(line("退款", PAYMENT, "", "2.00"))));
    }

    @Test
    @Sql("classpath:membership_finance_fixture.sql")
    void countsOnlyPaidLocalPurchasesAndShowsPendingChannelReceiptsSeparately() {
        assertEquals("19.90", report(DAY).local.membershipPaid.toPlainString());
        finance.importFile(
                admin,
                tenant,
                DAY,
                0,
                file(
                        paid()
                                + memberLine(MEMBER, "20261110991", "19.90")
                                + memberLine(PENDING_MEMBER, "20261110993", "29.90")));
        DailyReconciliation.Report r = report(DAY);
        assertEquals("25.36", r.local.paid.toPlainString());
        assertEquals("49.80", r.channel.membershipPaid.toPlainString());
        assertEquals(2, r.channel.membershipPayments);
        DailyReconciliation.Entry pending =
                r.items.stream().filter(e -> PENDING_MEMBER.equals(e.number)).findFirst().get();
        assertEquals(PENDING_MEMBER, pending.membershipPurchaseNo);
        assertNull(pending.localAmount);
        assertTrue(pending.reason.contains("仅渠道"));
        DailyReconciliation.Report scoped =
                finance.report(admin, tenant, DAY, station, false, 1, 30);
        assertEquals(0, scoped.local.membershipPayments);
        assertEquals("5.46", scoped.channel.paid.toPlainString());
        assertTrue(scoped.items.stream().noneMatch(e -> e.membershipPurchaseNo != null));
    }

    @Test
    @Sql("classpath:membership_finance_fixture.sql")
    void conflictingReferencesStayAtOperator() {
        finance.importFile(admin, tenant, DAY, 0, file(memberLine(MEMBER, "2026111001", "19.90")));
        DailyReconciliation.Report all = report(DAY);
        DailyReconciliation.Entry mixed =
                all.items.stream().filter(e -> MEMBER.equals(e.number)).findFirst().get();
        assertTrue(mixed.conflictingReferences);
        assertEquals(MEMBER, mixed.membershipPurchaseNo);
        assertEquals("19.90", all.channel.paid.toPlainString());
        assertEquals(0, all.channel.membershipPayments);
        assertEquals(
                0, finance.report(admin, tenant, DAY, station, false, 1, 30).channel.paid.signum());
    }

    @Test
    @Sql("classpath:membership_finance_fixture.sql")
    void membershipDateMismatchUsesStatementDayOnceAndKeepsReviewHistory() {
        long previous =
                DAY.minusDays(1)
                        .atStartOfDay(ZoneId.of("Asia/Shanghai"))
                        .toInstant()
                        .toEpochMilli();
        db.update("UPDATE member_purchase SET channel_ms=? WHERE purchase_no=?", previous, MEMBER);
        assertEquals(1, report(DAY.minusDays(1)).local.membershipPayments);
        finance.importFile(admin, tenant, DAY, 0, file(memberLine(MEMBER, "20261110991", "18.90")));
        DailyReconciliation.Entry e =
                report(DAY).items.stream().filter(i -> MEMBER.equals(i.number)).findFirst().get();
        assertTrue(e.reason.contains("日期"));
        assertTrue(e.reason.contains("金额"));
        assertEquals(0, report(DAY.minusDays(1)).local.membershipPayments);
        ReconciliationController.Decision d = new ReconciliationController.Decision();
        d.kind = "PAYMENT";
        d.number = MEMBER;
        d.evidenceHash = e.evidenceHash;
        d.note = "已核查会员原单";
        finance.review(admin, tenant, DAY, d);
        finance.importFile(admin, tenant, DAY, 1, file(memberLine(MEMBER, "20261110991", "19.90")));
        assertEquals(
                MEMBER,
                finance.history(admin, tenant, DAY, 1, 30).get(0).evidence.membershipPurchaseNo);
        assertNull(
                report(DAY).items.stream()
                        .filter(i -> MEMBER.equals(i.number))
                        .findFirst()
                        .get()
                        .reviewNote);
    }

    @Test
    @Sql("classpath:membership_finance_fixture.sql")
    void archivedReviewsFollowOwnershipEvenAfterTheStatementIsReplaced() {
        String unknown = "oldmerchantref", trade = "20261110998";
        finance.importFile(
                admin,
                tenant,
                DAY,
                0,
                file(paid().replace("5.46", "5.45") + memberLine(unknown, trade, "19.90")));
        for (DailyReconciliation.Entry entry : report(DAY).items) {
            if (!java.util.Arrays.asList(unknown, PAYMENT).contains(entry.number)) continue;
            ReconciliationController.Decision d = new ReconciliationController.Decision();
            d.kind = entry.kind;
            d.number = entry.number;
            d.evidenceHash = entry.evidenceHash;
            d.note = "已查原始证据";
            finance.review(admin, tenant, DAY, d);
        }
        assertEquals(2, finance.history(admin, tenant, DAY, 1, 10).size());
        finance.importFile(admin, tenant, DAY, 1, file(paid()));
        db.update(
                "UPDATE member_purchase SET trade_no=? WHERE purchase_no=?", trade, FOREIGN_MEMBER);
        assertEquals(PAYMENT, finance.history(admin, tenant, DAY, 1, 1).get(0).number);
        assertTrue(finance.history(admin, tenant, DAY, 2, 1).isEmpty());
    }
}
