package com.starcharge.server;

import static com.starcharge.server.DailyReconciliationTest.*;

import static org.junit.jupiter.api.Assertions.*;

import com.starcharge.server.admin.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:memberFinanceImports;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
class MembershipFinanceImportTest {
    @Autowired DailyReconciliation finance;
    @Autowired JdbcTemplate db;

    // Each call runs in its own committed or rolled-back service transaction.
    @Test
    @Sql({
        "classpath:fixtures/demo.sql",
        "classpath:fixtures/demo_equipment.sql",
        "classpath:fixtures/demo_admin.sql",
        "classpath:finance_fixture.sql",
        "classpath:membership_finance_fixture.sql"
    })
    void foreignMembershipByNumberOrTradeLeavesPreviousRevisionIntact() {
        long tenant =
                db.queryForObject(
                        "SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'", Long.class);
        long admin =
                db.queryForObject(
                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        finance.importFile(admin, tenant, DAY, 0, file(memberLine(MEMBER, "20261110991", "19.90")));
        for (String row :
                new String[] {
                    memberLine(FOREIGN_MEMBER, "8000001", "19.90"),
                    memberLine("unknown", "20261110992", "19.90")
                }) {
            AdminProblem error =
                    assertThrows(
                            AdminProblem.class,
                            () -> finance.importFile(admin, tenant, DAY, 1, file(row)));
            assertEquals("INVALID_STATEMENT", error.code);
            DailyReconciliation.Report report =
                    finance.report(admin, tenant, DAY, null, false, 1, 30);
            assertEquals(1, report.revision);
            assertEquals("19.90", report.channel.membershipPaid.toPlainString());
        }
    }
}
