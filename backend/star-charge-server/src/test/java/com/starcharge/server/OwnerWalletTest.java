package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.starcharge.server.owner.OwnerWallet;
import com.starcharge.server.owner.OwnerWallet.*;
import com.starcharge.server.security.AdminTokens;
import com.starcharge.server.security.OwnerTokens;
import java.util.*;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        properties = {
            "spring.datasource.url=jdbc:h2:mem:ownerWallet;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@AutoConfigureMockMvc
@Transactional
class OwnerWalletTest {
    private static final String PATH = "/api/v1/owners/wallet";
    @Autowired OwnerWallet wallet;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired OwnerTokens owners;
    @Autowired AdminTokens admins;
    long owner, other, tenantA, tenantB;

    @BeforeAll
    static void seed(@Autowired DataSource ds) {
        ResourceDatabasePopulator seed = new ResourceDatabasePopulator();
        for (String path :
                Arrays.asList(
                        "fixtures/demo.sql",
                        "fixtures/demo_equipment.sql",
                        "fixtures/demo_admin.sql",
                        "finance_fixture.sql",
                        "wallet_fixture.sql")) seed.addScript(new ClassPathResource(path));
        seed.execute(ds);
    }

    @BeforeEach
    void ids() {
        owner = id("SELECT id FROM charge_owner WHERE phone='13900006543'");
        other = id("SELECT id FROM charge_owner WHERE phone='13900006544'");
        tenantA = id("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        tenantB = id("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
    }

    long id(String sql) {
        return db.queryForObject(sql, Long.class);
    }

    @Test
    void showsBookedMoneyAndActualDiscountsIncludingZeroCashAndLegacyBills() {
        WalletPage all = wallet.list(owner, null, null, null, 20);
        assertEquals(5, all.items.size());
        assertEquals(2, all.operators.size());
        assertEquals("5.46", all.summary.paid.toPlainString());
        assertEquals("8.00", all.summary.discounted.toPlainString());
        assertEquals("5.46", all.summary.refunded.toPlainString());
        assertEquals("0.00", all.summary.getNetPaid().toPlainString());
        WalletEntry redeemed = wallet.list(owner, tenantB, null, null, 20).items.get(0);
        assertEquals(WalletKind.DISCOUNT, redeemed.kind);
        assertEquals("7.00", redeemed.amount.toPlainString());
        assertEquals("乙站十元券", redeemed.couponName);
        assertNull(redeemed.tradeNo);
        WalletPage legacy = wallet.list(owner, tenantA, WalletKind.DISCOUNT, null, 20);
        assertEquals(1, legacy.items.size());
        assertNull(legacy.items.get(0).couponNo);
        assertEquals("1.00", legacy.summary.discounted.toPlainString());
        assertEquals("5.46", legacy.summary.paid.toPlainString());
    }

    @Test
    void paginatesTiedPostingTimesAndKeepsEachRefundSeparate() {
        db.update("UPDATE payment_record SET recorded_ms=1794326370000,channel_ms=1794326300000");
        List<String> seen = new ArrayList<>();
        String cursor = null;
        do {
            WalletPage page = wallet.list(owner, null, null, cursor, 1);
            WalletEntry entry = page.items.get(0);
            seen.add(entry.referenceNo);
            cursor = page.nextCursor;
            if (entry.kind == WalletKind.PAYMENT)
                assertEquals(Long.valueOf(1794326300000L), entry.channelAt);
            assertTrue(seen.size() <= 5);
        } while (cursor != null);
        assertEquals(5, new HashSet<>(seen).size());
        assertEquals(
                wallet.list(owner, null, null, null, 20).items.stream()
                        .map(e -> e.referenceNo)
                        .collect(Collectors.toList()),
                seen);
        WalletPage refunds = wallet.list(owner, tenantA, WalletKind.REFUND, null, 2);
        assertNull(refunds.nextCursor);
        assertEquals(
                Arrays.asList("3.46", "2.00"),
                refunds.items.stream()
                        .map(e -> e.amount.toPlainString())
                        .collect(Collectors.toList()));
        assertTrue(
                refunds.items.stream()
                        .allMatch(
                                e ->
                                        "2026111001".equals(e.tradeNo)
                                                && DailyReconciliationTest.PAYMENT.equals(
                                                        e.paymentNo)));
    }

    @Test
    void excludesUnpostedPaymentsAndRefundsAndKeepsHistoricalPrecision() {
        db.update("DELETE FROM refund_record WHERE refund_no=?", DailyReconciliationTest.SECOND);
        db.update(
                "UPDATE refund_order SET state='PROCESSING' WHERE refund_no=?",
                DailyReconciliationTest.SECOND);
        db.update(
                "INSERT INTO payment_order(payment_no,order_no,tenant_id,app_id,seller_id,amount,state,created_ms,expires_ms,next_check_ms) SELECT '44444444444444444444444444444444',order_no,tenant_id,'1','2',0.78,'CLOSED',1,2,0 FROM charge_order WHERE owner_id=?",
                other);
        WalletPage a = wallet.list(owner, tenantA, null, null, 20);
        assertEquals("2.00", a.summary.refunded.toPlainString());
        assertEquals("3.46", a.summary.getNetPaid().toPlainString());
        db.update(
                "UPDATE charge_bill SET electricity_fee=12345678901234567890.89,discount_amount=12345678901234567890.11 WHERE order_no='aaaaaaaa-0000-0000-0000-000000000001'");
        WalletPage b = wallet.list(other, null, null, null, 20);
        assertEquals(1, b.items.size());
        assertEquals("0.00", b.summary.paid.toPlainString());
        assertEquals("12345678901234567890.11", b.summary.discounted.toPlainString());
        assertTrue(wallet.list(other, tenantB, null, null, 20).items.isEmpty());
        assertEquals(1, b.operators.size());
    }

    @Test
    void httpBindsIdentityToOwnerTokenAndValidatesFilters() throws Exception {
        String auth = "Bearer " + owners.issue(other);
        http.perform(get(PATH)).andExpect(status().isUnauthorized());
        http.perform(get(PATH).header("Authorization", "Bearer " + admins.issue(owner)))
                .andExpect(status().isUnauthorized());
        http.perform(
                        get(PATH)
                                .header("Authorization", auth)
                                .param("ownerId", String.valueOf(owner)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.summary.discounted").value("2.22"))
                .andExpect(jsonPath("$.data.operators.length()").value(1));
        for (String cursor :
                Arrays.asList(
                        "bad", "1:UNKNOWN:2", "1:PAYMENT:0", "99999999999999999999999:PAYMENT:1"))
            http.perform(get(PATH).header("Authorization", auth).param("cursor", cursor))
                    .andExpect(status().isBadRequest());
        http.perform(get(PATH).header("Authorization", auth).param("kind", "OTHER"))
                .andExpect(status().isBadRequest());
        http.perform(get(PATH).header("Authorization", auth).param("size", "101"))
                .andExpect(status().isBadRequest());
        db.update("UPDATE charge_owner SET enabled=FALSE WHERE id=?", other);
        http.perform(get(PATH).header("Authorization", auth)).andExpect(status().isUnauthorized());
    }
}
