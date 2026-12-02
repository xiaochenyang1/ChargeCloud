package com.starcharge.server;

import static com.starcharge.server.MembershipLevelsTest.level;
import static com.starcharge.server.MembershipLevelsTest.terms;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.CouponCampaignController.PublishCouponCampaign;
import com.starcharge.server.admin.CouponCampaigns;
import com.starcharge.server.admin.MembershipLevels;
import com.starcharge.server.payment.MembershipPurchases;
import com.starcharge.server.security.AdminTokens;
import com.starcharge.server.security.OwnerTokens;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${DIRECTORY_IT_DB_URL:jdbc:h2:mem:directory;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${DIRECTORY_IT_DB_USER:sa}",
            "spring.datasource.password=${DIRECTORY_IT_DB_PASSWORD:}",
            "billing.worker.enabled=false",
            "refund.reconciliation-cron=-",
            "payment.reconciliation-cron=-",
            "membership.reconciliation-cron=-"
        })
@AutoConfigureMockMvc
@Transactional
class OperatorMembersTest {
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired AdminTokens admins;
    @Autowired OwnerTokens owners;
    @Autowired ObjectMapper json;
    @Autowired MembershipLevels levels;
    @Autowired MembershipPurchases purchases;
    @Autowired CouponCampaigns coupons;
    long actor, tenant, site;
    String path, auth;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        new ResourceDatabasePopulator(
                        new ClassPathResource("fixtures/demo.sql"),
                        new ClassPathResource("fixtures/demo_equipment.sql"),
                        new ClassPathResource("fixtures/demo_admin.sql"))
                .execute(source);
    }

    @BeforeEach
    void scope() {
        actor = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        tenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        site =
                number(
                        "SELECT id FROM charge_station WHERE tenant_id=? AND station_code='S01'",
                        tenant);
        auth = "Bearer " + admins.issue(actor);
        path = "/api/v1/admin/operators/" + tenant + "/members";
    }

    private long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private long owner(String phone) {
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES(?,'fixture')", phone);
        return number("SELECT id FROM charge_owner WHERE phone=?", phone);
    }

    private ResultActions query(String query, String token) throws Exception {
        return http.perform(get(path + query).header("Authorization", token));
    }

    private JsonNode page(String query) throws Exception {
        return json.readTree(
                        query(query, auth)
                                .andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray())
                .get("data");
    }

    private void order(long owner, String deviceCode) {
        db.update(
                "INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)"
                        + " SELECT ?,?,?,d.station_id,d.tenant_id,d.id,g.id,'测试站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,'PENDING_PAYMENT',1 FROM charge_gun g JOIN charge_device d ON d.id=g.device_id WHERE d.device_code=?",
                UUID.randomUUID().toString(),
                owner,
                UUID.randomUUID().toString(),
                deviceCode);
    }

    private MembershipPurchases.PurchaseRequest plan(long operator) {
        String key = UUID.randomUUID().toString();
        db.update(
                "INSERT INTO member_plan(tenant_id,request_id,name,price,duration_days,benefits,published) VALUES(?,?,'测试套餐',1,7,'说明',TRUE)",
                operator,
                key);
        MembershipPurchases.PurchaseRequest request = new MembershipPurchases.PurchaseRequest();
        request.planId = number("SELECT id FROM member_plan WHERE request_id=?", key);
        request.requestId = UUID.randomUUID().toString();
        request.expectedRevision = 1;
        return request;
    }

    private long campaign(long admin, long station) {
        PublishCouponCampaign request = new PublishCouponCampaign();
        request.name = "名单验收券";
        request.requestId = UUID.randomUUID();
        request.amount = BigDecimal.ONE;
        request.minimumAmount = BigDecimal.ZERO;
        request.validDays = BigDecimal.TEN;
        request.claimDays = BigDecimal.TEN;
        request.quantity = BigDecimal.TEN;
        return Long.parseLong(coupons.publish(admin, station, request).id);
    }

    @Test
    void onlyAnEnabledOperatorAdminCanSeeTheRosterOrItsRevision() throws Exception {
        long member = owner("13829000001");
        order(member, "DEMO_A-PILE-01");
        String detail = "/" + member + "/spending";
        String profile = "/" + member;
        http.perform(get(path + detail)).andExpect(status().isUnauthorized());
        http.perform(get(path + profile)).andExpect(status().isUnauthorized());
        query(detail, "Bearer " + owners.issue(member)).andExpect(status().isUnauthorized());
        query(profile, "Bearer " + owners.issue(member)).andExpect(status().isUnauthorized());
        for (String resource : Arrays.asList("/coupons", "/points", "/activity")) {
            http.perform(get(path + profile + resource)).andExpect(status().isUnauthorized());
            query(profile + resource, "Bearer " + owners.issue(member)).andExpect(status().isUnauthorized());
        }
        http.perform(get(path)).andExpect(status().isUnauthorized());
        query("", "Bearer " + owners.issue(owner("13828000001")))
                .andExpect(status().isUnauthorized());
        long outsider = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        String outsiderToken = "Bearer " + admins.issue(outsider);
        query("?revision=99", outsiderToken).andExpect(status().isNotFound());
        query(detail, outsiderToken).andExpect(status().isNotFound());
        query(profile, outsiderToken).andExpect(status().isNotFound());
        for (String resource : Arrays.asList("/coupons", "/points", "/activity"))
            query(profile + resource, outsiderToken).andExpect(status().isNotFound());
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", outsider, tenant);
        db.update(
                "INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='STATION_MANAGER'",
                outsider,
                tenant);
        db.update(
                "INSERT INTO sys_admin_station(admin_id,tenant_id,station_id) VALUES(?,?,?)",
                outsider,
                tenant,
                site);
        query("?rank=0", outsiderToken).andExpect(status().isNotFound());
        query(detail, outsiderToken).andExpect(status().isNotFound());
        query(profile, outsiderToken).andExpect(status().isNotFound());
        for (String resource : Arrays.asList("/coupons", "/points", "/activity"))
            query(profile + resource, outsiderToken).andExpect(status().isNotFound());
        db.update("INSERT INTO sys_platform_admin(admin_id) VALUES(?)", outsider);
        query("", outsiderToken).andExpect(status().isNotFound());
        query(detail, outsiderToken).andExpect(status().isNotFound());
        query(profile, outsiderToken).andExpect(status().isNotFound());
        for (String resource : Arrays.asList("/coupons", "/points", "/activity"))
            query(profile + resource, outsiderToken).andExpect(status().isNotFound());
        for (String invalid :
                Arrays.asList(
                        "rank=-1", "rank=21", "revision=-1", "afterId=-1", "size=0", "size=101"))
            query("?" + invalid, auth).andExpect(status().isBadRequest());
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE id=?", tenant);
        query("?revision=99", auth).andExpect(status().isNotFound());
        query(detail, auth).andExpect(status().isNotFound());
        query(profile, auth).andExpect(status().isNotFound());
        for (String resource : Arrays.asList("/coupons", "/points", "/activity"))
            query(profile + resource, auth).andExpect(status().isNotFound());
    }

    @Test
    void unpaidOrdersAndUnusedCouponsGiveZeroSpendingButUnrelatedOwnersAreNotVisible()
            throws Exception {
        long charging = owner("13829000011"),
                buying = owner("13829000012"),
                claiming = owner("13829000013");
        order(charging, "DEMO_A-PILE-01");
        purchases.create(buying, plan(tenant));
        coupons.claim(claiming, campaign(actor, site));
        for (long member : Arrays.asList(charging, buying, claiming)) {
            JsonNode data = page("/" + member + "/spending");
            JsonNode profile = page("/" + member);
            assertEquals(data, profile.path("spending"));
            assertEquals(member == charging ? 1 : 0, profile.at("/orders/items").size());
            assertTrue(profile.path("levelName").isNull());
            assertEquals("0.00", data.get("chargingPaid").textValue());
            assertEquals("0.00", data.get("membershipPaid").textValue());
            assertEquals(0, data.get("chargingCount").intValue());
            assertEquals(0, data.get("membershipCount").intValue());
            assertEquals(0, data.get("refundCount").intValue());
            for (JsonNode amount : data.get("summary")) assertEquals("0.00", amount.textValue());
        }
        long foreign = owner("13829000014"), unrelated = owner("13829000015");
        order(foreign, "DEMO_B-PILE-01");
        for (long hidden : Arrays.asList(foreign, unrelated, Long.MAX_VALUE)) {
            query("/" + hidden + "/spending", auth)
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            query("/" + hidden, auth).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        query("/0/spending", auth).andExpect(status().isBadRequest());
    }

    @Test
    void profilePagesOnlyTheSelectedMemberAndTenantEvenForAMultiTenantAdmin() throws Exception {
        long member = owner("13829000021"), otherMember = owner("13829000022");
        long other = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", actor, other);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='OPERATOR_ADMIN'", actor, other);
        order(member, "DEMO_A-PILE-01");
        order(otherMember, "DEMO_A-PILE-01");
        order(member, "DEMO_B-PILE-01");
        order(member, "DEMO_A-PILE-01");
        levels.publish(actor, tenant, terms(0, level("基础", 0)));
        String path = "/" + member;
        query(path + "?size=1", auth).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        JsonNode first = page(path + "?size=1");
        assertEquals("基础", first.path("levelName").asText());
        assertEquals("138****0021", first.at("/member/maskedPhone").asText());
        assertEquals(1, first.at("/orders/items").size());
        assertEquals("DEMO_A-PILE-01", first.at("/orders/items/0/deviceCode").asText());
        assertEquals(first.at("/orders/items/0/id"), first.at("/orders/nextBeforeId"));
        JsonNode last = page(path + "?size=1&beforeId=" + first.at("/orders/nextBeforeId").asText());
        assertEquals(1, last.at("/orders/items").size());
        assertEquals(Long.toString(member), last.at("/orders/items/0/ownerId").asText());
        assertEquals("DEMO_A-PILE-01", last.at("/orders/items/0/deviceCode").asText());
        assertNotEquals(first.at("/orders/items/0/orderNo"), last.at("/orders/items/0/orderNo"));
        assertTrue(last.at("/orders/nextBeforeId").isNull());
        assertEquals(first.path("spending"), last.path("spending"));
        for (String invalid : Arrays.asList("beforeId=0", "beforeId=9223372036854775808", "size=0", "size=101"))
            query(path + "?" + invalid, auth).andExpect(status().isBadRequest());
        levels.publish(actor, tenant, terms(1));
        assertTrue(page(path).path("levelName").isNull());
    }

    @Test
    @Sql({"/finance_fixture.sql", "/wallet_fixture.sql", "/membership_finance_fixture.sql"})
    void activityMergesOnlyOwnerAndTenantEventsAndPagesThroughTimestampTies() throws Exception {
        long member = number("SELECT id FROM charge_owner WHERE phone='13900006543'");
        long other = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", actor, other);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='OPERATOR_ADMIN'", actor, other);
        db.update("UPDATE charge_order SET started_ms=created_ms,ended_ms=1794326400000 WHERE order_no='11111111-0000-0000-0000-000000000001'");
        db.update("UPDATE refund_record SET recorded_ms=1794326590000 WHERE tenant_id=?", tenant);
        coupons.claim(member, campaign(actor, site));

        String activity = "/" + member + "/activity";
        query(activity, auth).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        JsonNode all = page(activity).path("items");
        List<String> kinds = new ArrayList<>(), ids = new ArrayList<>();
        for (JsonNode event : all) {
            kinds.add(event.path("kind").asText());
            ids.add(event.path("id").asText());
        }
        assertEquals(Arrays.asList("COUPON_ISSUED", "REFUND", "REFUND", "PAYMENT", "MEMBERSHIP_PAID",
                "CHARGING_ENDED", "ORDER_CREATED", "CHARGING_STARTED"), kinds);
        assertEquals(8, new HashSet<>(ids).size());
        assertEquals("3.46", all.get(1).path("amount").asText());
        assertEquals("2.00", all.get(2).path("amount").asText());
        assertEquals("5.46", all.get(3).path("amount").asText());
        assertEquals("19.90", all.get(4).path("amount").asText());
        assertEquals("11111111-0000-0000-0000-000000000001", all.get(3).path("referenceNo").asText());
        assertTrue(all.get(5).path("amount").isNull());
        assertFalse(all.toString().contains("2026111001"));
        assertFalse(all.toString().contains("20261110991"));
        assertFalse(all.toString().contains("另一车主"));
        assertFalse(all.toString().contains("乙站"));

        String cursor = "";
        for (String id : ids) {
            JsonNode batch = page(activity + "?size=1" + cursor);
            assertEquals(1, batch.path("items").size());
            assertEquals(id, batch.at("/items/0/id").asText());
            cursor = batch.path("nextCursor").isNull() ? "" : "&cursor=" + batch.path("nextCursor").asText();
            assertEquals(id.equals(ids.get(ids.size() - 1)), cursor.isEmpty());
        }
        http.perform(get("/api/v1/admin/operators/" + other + "/members/" + member + "/activity").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(3));
        long pendingOnly = owner("13829000032");
        purchases.create(pendingOnly, plan(tenant));
        JsonNode empty = page("/" + pendingOnly + "/activity");
        assertTrue(empty.path("items").isEmpty());
        assertTrue(empty.path("nextCursor").isNull());
        query("/" + owner("13829000033") + "/activity", auth).andExpect(status().isNotFound());
        for (String invalid : Arrays.asList("size=0", "size=101", "cursor=1:OTHER:1", "cursor=1:REFUND:0",
                "cursor=9223372036854775808:REFUND:1", "cursor=", "cursor=1:REFUND"))
            query(activity + "?" + invalid, auth).andExpect(status().isBadRequest());
    }

    @Test
    @Sql({"/finance_fixture.sql", "/wallet_fixture.sql", "/membership_finance_fixture.sql"})
    void benefitsPageOnlyTheRequestedTenantAndMemberWithoutChangingOwnerViews() throws Exception {
        long member = number("SELECT id FROM charge_owner WHERE phone='13900006543'");
        long otherMember = number("SELECT id FROM charge_owner WHERE phone='13900006544'");
        long other = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", actor, other);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='OPERATOR_ADMIN'", actor, other);
        long older = campaign(actor, site);
        coupons.claim(member, older);
        db.update("UPDATE charge_owner_coupon SET issued_ms=1,expires_ms=2 WHERE campaign_id=? AND owner_id=?", older, member);
        coupons.claim(otherMember, older);
        coupons.claim(member, campaign(actor, site));

        String couponPath = "/" + member + "/coupons";
        query(couponPath, auth).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        JsonNode firstCoupon = page(couponPath + "?size=1");
        assertEquals("AVAILABLE", firstCoupon.at("/items/0/state").asText());
        assertEquals(firstCoupon.at("/items/0/id"), firstCoupon.path("nextBeforeId"));
        JsonNode lastCoupon = page(couponPath + "?size=1&beforeId=" + firstCoupon.path("nextBeforeId").asText());
        assertEquals(1, lastCoupon.path("items").size());
        assertEquals("EXPIRED", lastCoupon.at("/items/0/state").asText());
        assertTrue(lastCoupon.path("nextBeforeId").isNull());
        String otherPath = "/api/v1/admin/operators/" + other + "/members/" + member;
        http.perform(get(otherPath + "/coupons").header("Authorization", auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].state").value("USED"));

        db.update("INSERT INTO member_point_entry(purchase_id,payment_no,points_delta,recorded_ms)"
                + " SELECT id,'11111111111111111111111111111111',5,1 FROM member_purchase WHERE purchase_no='Maaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'");
        db.update("INSERT INTO member_point_entry(purchase_id,refund_no,points_delta,recorded_ms)"
                + " SELECT id,'33333333333333333333333333333333',-5,2 FROM member_purchase WHERE purchase_no='Maaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa'");
        db.update("INSERT INTO member_point_entry(purchase_id,gift_purchase_id,points_delta,recorded_ms)"
                + " SELECT id,id,99,3 FROM member_purchase WHERE purchase_no='Mbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb'");
        String pointPath = "/" + member + "/points";
        query(pointPath, auth).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"));
        JsonNode firstPoint = page(pointPath + "?size=1");
        assertEquals(1, firstPoint.path("accounts").size());
        assertEquals(Long.toString(tenant), firstPoint.at("/accounts/0/tenantId").asText());
        assertEquals("0", firstPoint.at("/accounts/0/balance").asText());
        assertEquals("REFUND", firstPoint.at("/items/0/kind").asText());
        assertEquals("-5", firstPoint.at("/items/0/delta").asText());
        assertFalse(firstPoint.toString().contains("2026111001"));
        JsonNode lastPoint = page(pointPath + "?size=1&beforeId=" + firstPoint.path("nextBeforeId").asText());
        assertEquals(firstPoint.path("accounts"), lastPoint.path("accounts"));
        assertEquals("EARN", lastPoint.at("/items/0/kind").asText());
        assertTrue(lastPoint.path("nextBeforeId").isNull());
        assertTrue(page("/" + otherMember + "/points").path("accounts").isEmpty());
        http.perform(get(otherPath + "/points").header("Authorization", auth)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accounts[0].balance").value("99"))
                .andExpect(jsonPath("$.data.items[0].kind").value("MEMBERSHIP_GIFT"));
        http.perform(get("/api/v1/owners/points?tenantId=" + tenant).header("Authorization", "Bearer " + owners.issue(member)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.accounts.length()").value(2))
                .andExpect(jsonPath("$.data.items.length()").value(2));
        long unrelated = owner("13829000031");
        for (String resource : Arrays.asList("/coupons", "/points")) {
            query("/" + unrelated + resource, auth).andExpect(status().isNotFound());
            for (String invalid : Arrays.asList("beforeId=0", "size=0", "size=101"))
                query("/" + member + resource + "?" + invalid, auth).andExpect(status().isBadRequest());
        }
    }

    @Test
    @Sql({"/finance_fixture.sql", "/wallet_fixture.sql", "/membership_finance_fixture.sql"})
    void spendingMatchesScopedWalletButNeverReturnsItsOtherOperatorsOrChannelDetails()
            throws Exception {
        long member = number("SELECT id FROM charge_owner WHERE phone='13900006543'");
        String detail = "/" + member + "/spending";
        JsonNode stats = page(detail);
        assertEquals(6, stats.size());
        assertEquals("5.46", stats.get("chargingPaid").textValue());
        assertEquals("19.90", stats.get("membershipPaid").textValue());
        assertEquals(1, stats.get("chargingCount").intValue());
        assertEquals(1, stats.get("membershipCount").intValue());
        assertEquals(2, stats.get("refundCount").intValue());
        assertEquals("1.00", stats.at("/summary/discounted").textValue());
        assertEquals("25.36", stats.at("/summary/paid").textValue());
        assertEquals("5.46", stats.at("/summary/refunded").textValue());
        assertEquals("19.90", stats.at("/summary/netPaid").textValue());
        JsonNode profile = page("/" + member);
        assertEquals(stats, profile.path("spending"));
        assertEquals("5.46", profile.at("/orders/items/0/paidAmount").textValue());
        for (String hidden : Arrays.asList("13900006543", "tradeNo", "paymentNo", "qrToken", "passwordHash"))
            assertFalse(profile.toString().contains(hidden), hidden);
        JsonNode wallet =
                json.readTree(
                                http.perform(
                                                get("/api/v1/owners/wallet")
                                                        .param("tenantId", String.valueOf(tenant))
                                                        .param("size", "1")
                                                        .header(
                                                                "Authorization",
                                                                "Bearer " + owners.issue(member)))
                                        .andExpect(status().isOk())
                                        .andReturn()
                                        .getResponse()
                                        .getContentAsByteArray())
                        .get("data");
        assertEquals(2, wallet.get("operators").size());
        assertEquals(stats.get("summary"), wallet.get("summary"));
        long other = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        String otherToken =
                "Bearer "
                        + admins.issue(
                                number("SELECT id FROM sys_admin WHERE username='demo_admin_b'"));
        http.perform(
                        get("/api/v1/admin/operators/" + other + "/members" + detail)
                                .header("Authorization", otherToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.chargingPaid").value("0.00"))
                .andExpect(jsonPath("$.data.summary.discounted").value("7.00"))
                .andExpect(jsonPath("$.data.summary.netPaid").value("19.90"));
    }

    @Test
    void mergesTenantScopedOrderPurchaseAndCouponHoldersWithoutReturningGlobalAccounts()
            throws Exception {
        long charging = owner("13828000101"),
                buying = owner("13828000102"),
                claiming = owner("13828000103"),
                foreign = owner("13828000104");
        owner("13828000105");
        long other = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        order(charging, "DEMO_A-PILE-01");
        order(charging, "DEMO_A-PILE-01");
        purchases.create(charging, plan(tenant));
        purchases.create(buying, plan(tenant));
        long coupon = campaign(actor, site);
        coupons.claim(charging, coupon);
        coupons.claim(claiming, coupon);
        order(foreign, "DEMO_B-PILE-01");
        purchases.create(foreign, plan(other));
        coupons.claim(
                foreign,
                campaign(
                        number("SELECT id FROM sys_admin WHERE username='demo_admin_b'"),
                        number(
                                "SELECT id FROM charge_station WHERE tenant_id=? AND station_code='S01'",
                                other)));
        JsonNode first = page("?size=2&rank=0");
        assertEquals(2, first.get("items").size());
        assertEquals("0", first.at("/items/0/balance").asText());
        assertEquals(String.valueOf(charging), first.at("/items/0/ownerId").asText());
        assertEquals("138****0101", first.at("/items/0/maskedPhone").asText());
        assertEquals(4, first.at("/items/0").size());
        assertTrue(first.at("/items/0/levelRank").isNull());
        assertEquals(String.valueOf(buying), first.at("/nextAfterId").asText());
        JsonNode last = page("?size=2&revision=0&afterId=" + buying);
        assertEquals(1, last.get("items").size());
        assertEquals(String.valueOf(claiming), last.at("/items/0/ownerId").asText());
        assertTrue(last.get("nextAfterId").isNull());
        assertEquals(0, page("?rank=1").get("items").size());
    }

    @Test
    void publicationChangesInvalidatePagingAndWithdrawalKeepsRelationshipsUngraded()
            throws Exception {
        order(owner("13828000201"), "DEMO_A-PILE-01");
        order(owner("13828000202"), "DEMO_A-PILE-01");
        levels.publish(actor, tenant, terms(0, level("基础", 0), level("进阶", 5)));
        JsonNode first = page("?rank=1&revision=1&size=1");
        assertEquals(1, first.at("/items/0/levelRank").asInt());
        assertEquals("基础", first.at("/guide/levels/0/name").asText());
        assertEquals(0, page("?rank=0").get("items").size());
        assertEquals(0, page("?rank=20").get("items").size());
        levels.publish(actor, tenant, terms(1));
        query("?rank=1&revision=1&afterId=" + first.get("nextAfterId").asText(), auth)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("MEMBER_DIRECTORY_REVISION_CHANGED"));
        JsonNode withdrawn = page("?rank=0&revision=2");
        assertEquals(2, withdrawn.get("items").size());
        assertTrue(withdrawn.at("/items/1/levelRank").isNull());
        assertEquals(0, page("?rank=1").get("items").size());
    }
}
