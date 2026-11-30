package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.*;
import com.starcharge.server.admin.MembershipPlans.*;
import com.starcharge.server.security.AdminTokens;
import java.math.BigDecimal;
import java.util.*;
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
            "spring.datasource.url=jdbc:h2:mem:membershipPlans;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password=",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-"
        })
@AutoConfigureMockMvc
@Transactional
class MembershipPlansTest {
    @Autowired MembershipPlans plans;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    long a, b, admin, other;

    @BeforeAll
    static void seed(@Autowired DataSource ds) {
        new ResourceDatabasePopulator(
                        new ClassPathResource("fixtures/demo.sql"),
                        new ClassPathResource("fixtures/demo_admin.sql"))
                .execute(ds);
    }

    long id(String sql) {
        return db.queryForObject(sql, Long.class);
    }

    @BeforeEach
    void ids() {
        a = id("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        b = id("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        admin = id("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        other = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
    }

    static NewMemberPlan terms(String name) {
        NewMemberPlan t = new NewMemberPlan();
        t.requestId = UUID.randomUUID().toString();
        t.name = name;
        t.price = new BigDecimal("19.90");
        t.durationDays = BigDecimal.valueOf(30);
        t.benefits = "会员专属活动\n客服支持";
        return t;
    }

    @Test
    void creationIsScopedAndSafeToRetry() {
        NewMemberPlan t = terms("  月度会员  ");
        MemberPlan first = plans.create(admin, a, t);
        t.requestId = t.requestId.toUpperCase(Locale.ROOT);
        assertEquals(first.id, plans.create(admin, a, t).id);
        assertFalse(first.published);
        assertEquals(1, first.revision);
        assertEquals("月度会员", first.name);
        assertTrue(plans.catalog(null, 0, 20).items.isEmpty());
        assertTrue(plans.catalog(null, 0, 20).operators.isEmpty());
        t.name = "另一套餐";
        assertThrows(AdminProblem.class, () -> plans.create(admin, a, t));
        assertNotEquals(first.id, plans.create(other, b, t).id);
        assertEquals(
                2,
                id("SELECT COUNT(*) FROM sys_operation_log WHERE operation='MEMBER_PLAN_CREATE'"));
    }

    @Test
    void giftTermsPreserveOldClientsAndExplicitZeroChangesTheRevision() throws Exception {
        NewMemberPlan terms = terms("赠分套餐");
        MemberPlan saved = plans.create(admin, a, terms);
        assertEquals(0, saved.giftPoints);
        long plan = Long.parseLong(saved.id);
        terms.giftPoints = BigDecimal.valueOf(1000000);
        assertEquals(1000000, plans.edit(admin, a, plan, 1, terms).giftPoints);
        terms.giftPoints = null;
        terms.benefits = "更新文字不影响赠分";
        assertEquals(1000000, plans.edit(admin, a, plan, 2, terms).giftPoints);
        assertEquals(3, plans.edit(admin, a, plan, 3, terms).revision);
        terms.giftPoints = BigDecimal.ZERO;
        assertEquals(0, plans.edit(admin, a, plan, 3, terms).giftPoints);
        String path = "/api/v1/admin/operators/" + a + "/membership-plans";
        String auth = "Bearer " + tokens.issue(admin);
        ObjectNode body = json.valueToTree(terms("新赠分套餐"));
        for (String invalid : Arrays.asList("-1", "1.9", "1000001")) {
            body.put("giftPoints", new BigDecimal(invalid));
            http.perform(
                            post(path)
                                    .header("Authorization", auth)
                                    .contentType("application/json")
                                    .content(body.toString()))
                    .andExpect(status().isBadRequest());
        }
        body.put("giftPoints", 25);
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(body.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.giftPoints").value(25));
        body.remove("giftPoints");
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(body.toString()))
                .andExpect(status().isConflict());
    }

    @Test
    void giftCouponsValidateStationScopeAndVersionWithoutBreakingOlderEditors() throws Exception {
        String path = "/api/v1/admin/operators/" + a + "/membership-plans";
        String auth = "Bearer " + tokens.issue(admin);
        long station =
                id(
                        "SELECT MIN(id) FROM charge_station WHERE tenant_id="
                                + a
                                + " AND published=TRUE");
        long foreign =
                id(
                        "SELECT MIN(id) FROM charge_station WHERE tenant_id="
                                + b
                                + " AND published=TRUE");
        ObjectNode payload = json.valueToTree(terms("赠券月卡"));
        ObjectNode coupon =
                payload.putObject("giftCoupon")
                        .put("name", "停车充电券")
                        .put("stationId", foreign)
                        .put("amount", "2.00")
                        .put("minimumAmount", "3.00")
                        .put("validDays", 7);
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(payload.toString()))
                .andExpect(status().isNotFound());
        coupon.put("stationId", station).put("payPercent", 80);
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(payload.toString()))
                .andExpect(status().isBadRequest());
        coupon.put("couponType", "DISCOUNT").remove("amount");
        for (String invalid : Arrays.asList("0", "1.5", "3651")) {
            coupon.put("validDays", invalid);
            http.perform(
                            post(path)
                                    .header("Authorization", auth)
                                    .contentType("application/json")
                                    .content(payload.toString()))
                    .andExpect(status().isBadRequest());
        }
        coupon.put("validDays", 7);
        String created =
                http.perform(
                                post(path)
                                        .header("Authorization", auth)
                                        .contentType("application/json")
                                        .content(payload.toString()))
                        .andExpect(status().isOk())
                        .andExpect(
                                jsonPath("$.data.giftCoupon.stationId")
                                        .value(String.valueOf(station)))
                        .andExpect(jsonPath("$.data.giftCoupon.payPercent").value(80))
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        long planId = json.readTree(created).at("/data/id").asLong();
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(payload.toString()))
                .andExpect(status().isOk());
        coupon.put("validDays", 8);
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(payload.toString()))
                .andExpect(status().isConflict());
        assertEquals(1, id("SELECT COUNT(*) FROM member_coupon_offer"));
        plans.publish(admin, a, planId, 1, true);
        http.perform(
                        get("/api/v1/admin/stations")
                                .param("tenantId", String.valueOf(b))
                                .param("publicOnly", "true")
                                .header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(0));
        db.update("UPDATE charge_station SET operating_status='CLOSED' WHERE id=?", station);
        assertEquals(
                Boolean.FALSE,
                plans.managed(admin, a, 0, 20).items.get(0).giftCouponStationAvailable);
        assertTrue(plans.catalog(a, 0, 20).items.isEmpty());
        assertTrue(plans.catalog(a, 0, 20).operators.isEmpty());
        payload.remove("giftCoupon");
        String edit = path + "/" + planId + "?expectedRevision=2";
        http.perform(
                        put(edit)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(payload.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(2))
                .andExpect(jsonPath("$.data.giftCoupon.validDays").value(7));
        payload.putNull("giftCoupon");
        http.perform(
                        put(edit)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(payload.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.revision").value(3))
                .andExpect(jsonPath("$.data.giftCoupon").isEmpty());
        assertEquals(1, plans.catalog(a, 0, 20).items.size());
    }

    @Test
    void publishingEditingAndWithdrawingUseTheObservedVersion() {
        NewMemberPlan t = terms("银卡");
        long plan = Long.parseLong(plans.create(admin, a, t).id);
        assertEquals(1, plans.edit(admin, a, plan, 1, t).revision);
        assertEquals(2, plans.publish(admin, a, plan, 1, true).revision);
        assertEquals(2, plans.publish(admin, a, plan, 2, true).revision);
        t.price = new BigDecimal("29.90");
        t.durationDays = BigDecimal.valueOf(45);
        t.benefits = "更新后的权益";
        assertEquals(
                409,
                assertThrows(AdminProblem.class, () -> plans.edit(admin, a, plan, 1, t))
                        .status
                        .value());
        assertEquals(3, plans.edit(admin, a, plan, 2, t).revision);
        MemberPlan shown = plans.catalog(a, 0, 20).items.get(0);
        assertEquals("29.90", shown.price.toPlainString());
        assertEquals(45, shown.durationDays);
        assertEquals(t.benefits, shown.benefits);
        assertEquals(
                409,
                assertThrows(AdminProblem.class, () -> plans.publish(admin, a, plan, 2, false))
                        .status
                        .value());
        assertEquals(4, plans.publish(admin, a, plan, 3, false).revision);
        assertTrue(plans.catalog(a, 0, 20).items.isEmpty());
        assertEquals(
                4,
                id("SELECT COUNT(*) FROM sys_operation_log WHERE operation LIKE 'MEMBER_PLAN_%'"));
    }

    @Test
    void pagesAndOperatorOptionsContainOnlyPublishedEnabledPlans() {
        MemberPlan first = plans.create(admin, a, terms("A1")),
                hidden = plans.create(admin, a, terms("A2")),
                second = plans.create(other, b, terms("B1"));
        for (MemberPlan p : Arrays.asList(first, second))
            plans.publish(
                    p == first ? admin : other,
                    Long.parseLong(p.tenantId),
                    Long.parseLong(p.id),
                    1,
                    true);
        MemberCatalog all = plans.catalog(null, 0, 1);
        assertEquals(first.id, all.nextAfterId);
        assertEquals(2, all.operators.size());
        MemberCatalog next = plans.catalog(null, Long.parseLong(all.nextAfterId), 1);
        assertEquals(second.id, next.items.get(0).id);
        assertNull(next.nextAfterId);
        assertEquals(second.id, plans.catalog(b, 0, 20).items.get(0).id);
        assertEquals(
                hidden.id, plans.managed(admin, a, Long.parseLong(first.id), 1).items.get(0).id);
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE id=?", b);
        assertEquals(1, plans.catalog(null, 0, 20).operators.size());
        assertTrue(plans.catalog(b, 0, 20).items.isEmpty());
        assertThrows(AdminProblem.class, () -> plans.create(other, b, terms("停用")));
    }

    @Test
    void operatorsAndStationManagersCannotChangeAnotherScopesPlans() {
        long first = Long.parseLong(plans.create(admin, a, terms("A")).id);
        assertEquals(
                404,
                assertThrows(AdminProblem.class, () -> plans.publish(other, b, first, 1, true))
                        .status
                        .value());
        assertThrows(AdminProblem.class, () -> plans.edit(other, a, first, 1, terms("越权")));
        assertThrows(AdminProblem.class, () -> plans.managed(other, a, 0, 10));
        db.update(
                "UPDATE sys_admin_role SET role_id=(SELECT id FROM sys_role WHERE role_code='STATION_MANAGER') WHERE admin_id=?",
                admin);
        db.update(
                "INSERT INTO sys_admin_station(admin_id,tenant_id,station_id) SELECT ?,tenant_id,id FROM charge_station WHERE tenant_id=? AND station_code='S01'",
                admin,
                a);
        assertThrows(AdminProblem.class, () -> plans.create(admin, a, terms("站长草稿")));
        assertThrows(AdminProblem.class, () -> plans.publish(admin, a, first, 1, true));
        assertThrows(AdminProblem.class, () -> plans.managed(admin, a, 0, 10));
    }

    @Test
    void httpValidatesTermsAndExposesOnlyPublicFields() throws Exception {
        String path = "/api/v1/admin/operators/" + a + "/membership-plans",
                auth = "Bearer " + tokens.issue(admin);
        ObjectNode data = json.valueToTree(terms("银卡"));
        http.perform(get(path)).andExpect(status().isUnauthorized());
        for (String invalid : Arrays.asList("0.00", "-1", "1.001", "100000000"))
            http.perform(
                            post(path)
                                    .header("Authorization", auth)
                                    .contentType("application/json")
                                    .content(data.deepCopy().put("price", invalid).toString()))
                    .andExpect(status().isBadRequest());
        for (String invalid : Arrays.asList("0", "1.5", "2147483648"))
            http.perform(
                            post(path)
                                    .header("Authorization", auth)
                                    .contentType("application/json")
                                    .content(
                                            data.deepCopy()
                                                    .put("durationDays", invalid)
                                                    .toString()))
                    .andExpect(status().isBadRequest());
        http.perform(
                        post(path)
                                .header("Authorization", auth)
                                .contentType("application/json")
                                .content(data.deepCopy().put("benefits", " ").toString()))
                .andExpect(status().isBadRequest());
        String created =
                http.perform(
                                post(path)
                                        .header("Authorization", auth)
                                        .contentType("application/json")
                                        .content(data.toString()))
                        .andExpect(status().isOk())
                        .andReturn()
                        .getResponse()
                        .getContentAsString();
        String plan = json.readTree(created).at("/data/id").asText();
        http.perform(
                        put(path + "/" + plan + "/publication")
                                .header("Authorization", auth)
                                .param("expectedRevision", "1")
                                .param("published", "true"))
                .andExpect(status().isOk());
        http.perform(get("/api/v1/membership-plans"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].price").value("19.90"))
                .andExpect(jsonPath("$.data.items[0].requestId").doesNotExist());
        http.perform(get("/api/v1/membership-plans").param("size", "0"))
                .andExpect(status().isBadRequest());
    }
}
