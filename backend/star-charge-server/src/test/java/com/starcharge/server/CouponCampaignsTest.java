package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.AdminProblem;
import com.starcharge.server.admin.CouponCampaigns;
import com.starcharge.server.security.AdminTokens;
import com.starcharge.server.security.OwnerTokens;

import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.*;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;

import javax.sql.DataSource;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${COUPONS_IT_DB_URL:jdbc:h2:mem:couponCampaigns;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${COUPONS_IT_DB_USER:sa}",
            "spring.datasource.password=${COUPONS_IT_DB_PASSWORD:}",
            "billing.worker.enabled=false"
        })
@AutoConfigureMockMvc
class CouponCampaignsTest {
    private static final String CATALOG = "/api/v1/owners/coupon-campaigns";
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens admins;
    @Autowired OwnerTokens owners;
    @Autowired CouponCampaigns campaigns;
    long site, otherSite, ownerId;
    String operator, otherOperator, manager, owner, otherOwner;

    @BeforeAll
    static void seed(@Autowired DataSource source) {
        new ResourceDatabasePopulator(
                        new ClassPathResource("fixtures/demo.sql"),
                        new ClassPathResource("fixtures/demo_admin.sql"))
                .execute(source);
        JdbcTemplate seed = new JdbcTemplate(source);
        seed.update(
                "INSERT INTO sys_admin(username,password_hash) VALUES"
                    + " ('coupon_manager','fixture')");
        seed.update(
                "INSERT INTO sys_admin_tenant SELECT a.id,t.id FROM sys_admin a,operator_tenant t"
                    + " WHERE a.username='coupon_manager' AND t.tenant_code='DEMO_A'");
        seed.update(
                "INSERT INTO sys_admin_role SELECT g.admin_id,g.tenant_id,r.id FROM"
                    + " sys_admin_tenant g JOIN sys_admin a ON a.id=g.admin_id,sys_role r WHERE"
                    + " a.username='coupon_manager' AND r.role_code='STATION_MANAGER'");
        seed.update(
                "INSERT INTO sys_admin_station SELECT g.admin_id,g.tenant_id,s.id FROM"
                    + " sys_admin_tenant g JOIN sys_admin a ON a.id=g.admin_id JOIN charge_station"
                    + " s ON s.tenant_id=g.tenant_id WHERE a.username='coupon_manager'");
        seed.update(
                "INSERT INTO charge_owner(phone,password_hash) VALUES"
                    + " ('13912000001','fixture'),('13912000002','fixture'),('13912000003','fixture')");
    }

    private long number(String sql, Object... args) {
        return db.queryForObject(sql, Long.class, args);
    }

    private String admin(String username) {
        return "Bearer "
                + admins.issue(number("SELECT id FROM sys_admin WHERE username=?", username));
    }

    private String managed(long station) {
        return "/api/v1/admin/stations/" + station + "/coupon-campaigns";
    }

    private ObjectNode terms() {
        return json.createObjectNode()
                .put("requestId", UUID.randomUUID().toString())
                .put("name", "满五减一")
                .put("amount", "1.00")
                .put("minimumAmount", "5.00")
                .put("claimDays", 7)
                .put("validDays", 30)
                .put("quantity", 2);
    }

    @BeforeEach
    void reset() {
        db.update("DELETE FROM member_growth_entry");
        db.update("DELETE FROM member_growth_rule");
        db.update("DELETE FROM member_level_definition");
        db.update("DELETE FROM member_level_version");
        db.update("DELETE FROM charge_owner_coupon");
        db.update("DELETE FROM charge_coupon_campaign");
        db.update("DELETE FROM sys_operation_log");
        db.update(
                "UPDATE charge_station SET published=(station_code='S01'),"
                    + " operating_status='OPEN'");
        db.update("UPDATE operator_tenant SET enabled=TRUE");
        site = number("SELECT id FROM charge_station WHERE name='滨江示例站'");
        otherSite = number("SELECT id FROM charge_station WHERE name='城北示例站'");
        ownerId = number("SELECT id FROM charge_owner WHERE phone='13912000001'");
        owner = "Bearer " + owners.issue(ownerId);
        otherOwner =
                "Bearer "
                        + owners.issue(
                                number("SELECT id FROM charge_owner WHERE phone='13912000002'"));
        operator = admin("demo_admin_a");
        otherOperator = admin("demo_admin_b");
        manager = admin("coupon_manager");
    }

    private ResultActions publish(long station, String auth, ObjectNode body) throws Exception {
        return http.perform(
                post(managed(station))
                        .header("Authorization", auth)
                        .contentType("application/json")
                        .content(body.toString()));
    }

    private JsonNode ok(ResultActions request) throws Exception {
        return json.readTree(
                        request.andExpect(status().isOk())
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray())
                .get("data");
    }

    private ResultActions claim(long campaign, String auth) throws Exception {
        return http.perform(
                post(CATALOG + "/" + campaign + "/claim").header("Authorization", auth));
    }

    private JsonNode list(String query) throws Exception {
        return ok(http.perform(get(CATALOG + query).header("Authorization", owner)));
    }

    private long tenant(long station) {
        return number("SELECT tenant_id FROM charge_station WHERE id=?", station);
    }

    private String levelOffers(long tenant) {
        return "/api/v1/owners/operators/" + tenant + "/level-benefits";
    }

    private void guide(long tenant, String token, int previous, int silverThreshold) throws Exception {
        ObjectNode request = json.createObjectNode()
                .put("requestId", UUID.randomUUID().toString()).put("expectedRevision", previous);
        request.putArray("levels")
                .add(json.createObjectNode().put("name", "普通").put("minGrowth", 0).put("description", "普通车主"))
                .add(json.createObjectNode().put("name", "银卡").put("minGrowth", silverThreshold).put("description", "银卡车主"));
        http.perform(put("/api/v1/admin/operators/" + tenant + "/membership-levels")
                        .header("Authorization", token).contentType("application/json").content(request.toString()))
                .andExpect(status().isOk());
    }

    private ResultActions configure(long station, long campaign, String token, int expected, int guide, int rank)
            throws Exception {
        return http.perform(put(managed(station) + "/" + campaign + "/level-benefit")
                .header("Authorization", token).contentType("application/json")
                .content(json.createObjectNode().put("expectedRevision", expected)
                        .put("guideRevision", guide).put("minRank", rank).toString()));
    }

    @Test
    void reservedBenefitsArePrivateAndConfigurationChecksScopeAndVersions() throws Exception {
        long tenant = tenant(site);
        guide(tenant, operator, 0, 10);
        long campaign = ok(publish(site, operator, terms().put("reserveForLevels", true))).get("id").asLong();
        assertTrue(list("").get("items").isEmpty());
        claim(campaign, owner).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("LEVEL_BENEFIT_UNAVAILABLE"));
        configure(site, campaign, otherOperator, 1, 1, 2).andExpect(status().isNotFound());
        configure(site, campaign, manager, 1, 1, 2).andExpect(status().isNotFound());
        configure(site, campaign, operator, 0, 1, 2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("BENEFIT_REVISION_CHANGED"));
        configure(site, campaign, operator, 1, 0, 2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LEVEL_GUIDE_CHANGED"));
        configure(site, campaign, operator, 1, 1, 2).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.benefitRevision").value(2));
        http.perform(get(levelOffers(tenant))).andExpect(status().isUnauthorized());
        http.perform(get(levelOffers(tenant)).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("LEVEL_REQUIRED"));
        http.perform(get(levelOffers(tenant(otherSite))).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        claim(campaign, owner).andExpect(status().isConflict());
        assertEquals(2, number("SELECT remaining FROM charge_coupon_campaign WHERE id=?", campaign));
    }

    @Test
    void withdrawnBenefitsDoNotReturnToPublicCatalogAndPreserveOriginalClaim() throws Exception {
        long tenant = tenant(site);
        guide(tenant, operator, 0, 10);
        long campaign = ok(publish(site, operator, terms())).get("id").asLong();
        configure(site, campaign, operator, 0, 1, 1).andExpect(status().isOk());
        assertTrue(list("").get("items").isEmpty());
        String coupon = ok(claim(campaign, owner)).get("couponNo").asText();
        assertEquals(coupon, ok(claim(campaign, owner)).get("couponNo").asText());
        http.perform(get(levelOffers(tenant)).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("CLAIMED"));
        guide(tenant, operator, 1, 20);
        configure(site, campaign, operator, 1, 1, 0).andExpect(status().isOk());
        assertTrue(list("").get("items").isEmpty());
        http.perform(get(levelOffers(tenant)).header("Authorization", owner)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        claim(campaign, otherOwner).andExpect(status().isConflict());
        assertEquals(coupon, ok(claim(campaign, owner)).get("couponNo").asText());
        assertEquals(1, number("SELECT remaining FROM charge_coupon_campaign WHERE id=?", campaign));
        assertEquals(1, number("SELECT COUNT(*) FROM sys_operation_log WHERE operation='COUPON_LEVEL_WITHDRAW'"));
    }

    @Test
    void refundDowngradeUsesCurrentGrowthAndDoesNotTakeBackAnIssuedCoupon(@Autowired DataSource source) throws Exception {
        new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo_equipment.sql"),
                new ClassPathResource("finance_fixture.sql")).execute(source);
        long tenant = tenant(site), otherTenant = tenant(otherSite);
        String member = "Bearer " + owners.issue(number("SELECT id FROM charge_owner WHERE phone='13900006543'"));
        guide(tenant, operator, 0, 10);
        guide(otherTenant, otherOperator, 0, 10);
        db.update("UPDATE charge_station SET published=TRUE WHERE id=?", otherSite);
        db.update("INSERT INTO member_growth_rule VALUES(?,1,?,3,1)", tenant, UUID.randomUUID().toString());
        db.update("INSERT INTO member_growth_entry(tenant_id,order_no,payment_no,earn_payment_no,rule_version,growth_delta,recorded_ms)"
                + " SELECT tenant_id,order_no,payment_no,payment_no,1,15,1 FROM payment_record WHERE tenant_id=?", tenant);
        long first = ok(publish(site, operator, terms())).get("id").asLong();
        long next = ok(publish(site, operator, terms())).get("id").asLong();
        long foreign = ok(publish(otherSite, otherOperator, terms())).get("id").asLong();
        configure(site, first, operator, 0, 1, 2).andExpect(status().isOk());
        configure(site, next, operator, 0, 1, 2).andExpect(status().isOk());
        configure(otherSite, foreign, otherOperator, 0, 1, 2).andExpect(status().isOk());
        http.perform(get(levelOffers(otherTenant)).header("Authorization", member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("LEVEL_REQUIRED"));
        claim(foreign, member).andExpect(status().isConflict());
        http.perform(get(levelOffers(tenant) + "?size=1").header("Authorization", member)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].status").value("AVAILABLE"))
                .andExpect(jsonPath("$.data.nextBeforeId").value(Long.toString(next)));
        String coupon = ok(claim(first, member)).get("couponNo").asText();
        guide(tenant, operator, 1, 12);
        db.update("INSERT INTO member_growth_entry(tenant_id,order_no,payment_no,refund_no,rule_version,growth_delta,recorded_ms)"
                + " SELECT r.tenant_id,p.order_no,p.payment_no,r.refund_no,1,-6,2 FROM refund_record r"
                + " JOIN payment_record p ON p.payment_no=r.payment_no WHERE r.refund_no='22222222222222222222222222222222'");
        http.perform(get(levelOffers(tenant) + "?beforeId=" + next).header("Authorization", member))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].status").value("CLAIMED"));
        claim(next, member).andExpect(status().isConflict());
        assertEquals(coupon, ok(claim(first, member)).get("couponNo").asText());
    }

    @Test
    void publicationAndClosureAreScopedValidatedAndSafeToRetry() throws Exception {
        ObjectNode body = terms();
        http.perform(get(CATALOG)).andExpect(status().isUnauthorized());
        http.perform(get(CATALOG).header("Authorization", operator))
                .andExpect(status().isUnauthorized());
        publish(site, owner, body).andExpect(status().isUnauthorized());
        for (String forbidden : Arrays.asList(otherOperator, manager)) {
            http.perform(get(managed(site)).header("Authorization", forbidden))
                    .andExpect(status().isNotFound());
            publish(site, forbidden, body).andExpect(status().isNotFound());
        }
        publish(site, operator, body.deepCopy().put("quantity", "1.5"))
                .andExpect(status().isBadRequest());
        publish(site, operator, body.deepCopy().put("claimDays", 0))
                .andExpect(status().isBadRequest());
        publish(site, operator, body.deepCopy().put("amount", "0.001"))
                .andExpect(status().isBadRequest());
        JsonNode created = ok(publish(site, operator, body));
        long campaign = created.get("id").asLong();
        assertEquals(created, ok(publish(site, operator, body)));
        publish(site, operator, body.put("quantity", 5)).andExpect(status().isConflict());
        String close = "/" + campaign + "/close";
        http.perform(post(managed(otherSite) + close).header("Authorization", otherOperator))
                .andExpect(status().isNotFound());
        http.perform(post(managed(site) + close).header("Authorization", manager))
                .andExpect(status().isNotFound());
        for (int attempt = 0; attempt < 2; attempt++)
            assertTrue(
                    ok(http.perform(post(managed(site) + close).header("Authorization", operator)))
                            .get("closed")
                            .asBoolean());
        assertEquals(
                1,
                number(
                        "SELECT COUNT(*) FROM sys_operation_log WHERE"
                            + " operation='COUPON_CAMPAIGN_PUBLISH'"));
        assertEquals(
                1,
                number(
                        "SELECT COUNT(*) FROM sys_operation_log WHERE"
                            + " operation='COUPON_CAMPAIGN_CLOSE'"));
        assertTrue(list("").get("items").isEmpty());
        claim(campaign, owner).andExpect(status().isConflict());
    }

    @Test
    void catalogPagesAndClaimRechecksStationTenantAndDeadline() throws Exception {
        long first = ok(publish(site, operator, terms())).get("id").asLong();
        long second = ok(publish(otherSite, otherOperator, terms())).get("id").asLong();
        long draft = number("SELECT id FROM charge_station WHERE station_code='DRAFT'");
        long hidden = ok(publish(draft, operator, terms())).get("id").asLong();
        claim(hidden, owner).andExpect(status().isNotFound());
        JsonNode page = list("?size=1");
        assertEquals(second, page.at("/items/0/id").asLong());
        page = list("?size=1&beforeId=" + page.get("nextBeforeId").asText());
        assertEquals(first, page.at("/items/0/id").asLong());
        assertTrue(page.get("nextBeforeId").isNull());
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE tenant_code='DEMO_B'");
        claim(second, owner).andExpect(status().isNotFound());
        db.update("UPDATE charge_station SET operating_status='CLOSED' WHERE id=?", site);
        assertTrue(list("").get("items").isEmpty());
        claim(first, owner).andExpect(status().isNotFound());
        db.update("UPDATE charge_station SET operating_status='OPEN' WHERE id=?", site);
        db.update(
                "UPDATE charge_coupon_campaign SET published_ms=1,claim_until_ms=? WHERE id=?",
                System.currentTimeMillis(),
                first);
        assertTrue(list("").get("items").isEmpty());
        claim(first, owner).andExpect(status().isConflict());
        assertEquals(0, number("SELECT COUNT(*) FROM charge_owner_coupon"));
    }

    @Test
    void claimedCouponBelongsToCallerAndOutlivesTheOffer() throws Exception {
        long campaign = ok(publish(site, operator, terms())).get("id").asLong();
        claim(campaign, operator).andExpect(status().isUnauthorized());
        JsonNode held = ok(claim(campaign, owner));
        assertEquals(
                30 * 86400000L, held.get("expiresAt").asLong() - held.get("issuedAt").asLong());
        assertEquals(5, held.get("minimumAmount").decimalValue().intValueExact());
        assertTrue(list("").get("items").isEmpty());
        assertEquals(
                1,
                ok(http.perform(get(CATALOG).header("Authorization", otherOwner)))
                        .get("items")
                        .size());
        ok(
                http.perform(
                        post(managed(site) + "/" + campaign + "/close")
                                .header("Authorization", operator)));
        claim(campaign, otherOwner).andExpect(status().isConflict());
        assertEquals(held, ok(claim(campaign, owner)));
        assertEquals(
                held,
                ok(http.perform(get("/api/v1/owners/coupons").header("Authorization", owner)))
                        .at("/items/0"));
        assertTrue(
                ok(http.perform(get("/api/v1/owners/coupons").header("Authorization", otherOwner)))
                        .get("items")
                        .isEmpty());
        assertThrows(
                DataIntegrityViolationException.class,
                () ->
                        db.update(
                                "UPDATE charge_owner_coupon SET station_id=? WHERE campaign_id=?",
                                otherSite,
                                campaign));
    }

    @Test
    void percentageCampaignValidatesTermsSnapshotsTheRateAndCannotChangeOnRetry() throws Exception {
        ObjectNode percent = terms().put("couponType", "DISCOUNT").put("payPercent", 85);
        publish(site, operator, percent).andExpect(status().isBadRequest());
        percent.remove("amount");
        for (String invalid : Arrays.asList("0", "100", "85.5"))
            publish(site, operator, percent.deepCopy().put("payPercent", invalid))
                    .andExpect(status().isBadRequest());
        publish(site, operator, percent.deepCopy().putNull("payPercent"))
                .andExpect(status().isBadRequest());
        publish(site, operator, percent.deepCopy().put("couponType", "FIXED"))
                .andExpect(status().isBadRequest());
        publish(site, operator, percent.deepCopy().put("couponType", 1))
                .andExpect(status().isBadRequest());
        publish(site, otherOperator, percent).andExpect(status().isNotFound());
        JsonNode campaign = ok(publish(site, operator, percent));
        assertEquals("DISCOUNT", campaign.get("couponType").asText());
        assertTrue(campaign.get("amount").isNull());
        assertEquals(85, list("").at("/items/0/payPercent").asInt());
        assertEquals(campaign, ok(publish(site, operator, percent)));
        publish(site, operator, percent.deepCopy().put("payPercent", 80))
                .andExpect(status().isConflict());
        publish(site, operator, terms().put("requestId", percent.get("requestId").asText()))
                .andExpect(status().isConflict());
        long id = campaign.get("id").asLong();
        JsonNode held = ok(claim(id, owner));
        assertEquals("DISCOUNT", held.get("couponType").asText());
        assertEquals(85, held.get("payPercent").asInt());
        assertTrue(held.get("amount").isNull());
        assertEquals(held, ok(claim(id, owner)));
        assertCheckViolation(
                "ck_owner_coupon_benefit",
                () -> db.update("UPDATE charge_owner_coupon SET amount=5 WHERE campaign_id=?", id));
        assertCheckViolation(
                "ck_campaign_benefit",
                () ->
                        db.update(
                                "UPDATE charge_coupon_campaign SET pay_percent=NULL WHERE id=?",
                                id));
        db.update("UPDATE charge_coupon_campaign SET pay_percent=70 WHERE id=?", id);
        assertEquals(held, ok(claim(id, owner)));
        assertEquals(70, ok(claim(id, otherOwner)).get("payPercent").asInt());
    }

    private void assertCheckViolation(String constraint, Runnable update) {
        Throwable cause = assertThrows(DataAccessException.class, update::run).getMostSpecificCause();
        assertTrue(cause instanceof SQLException);
        SQLException sql = (SQLException) cause;
        assertTrue("23513".equals(sql.getSQLState()) || sql.getErrorCode() == 3819, sql.getMessage());
        assertTrue(sql.getMessage().toLowerCase(Locale.ROOT).contains(constraint), sql.getMessage());
    }

    @Test
    void concurrentRetriesAndTwoOwnersRacingForTheLastCouponCannotOverissue() throws Exception {
        long campaign = ok(publish(site, operator, terms())).get("id").asLong();
        assertThrows(
                DataIntegrityViolationException.class,
                () -> campaigns.claim(Long.MAX_VALUE, campaign));
        assertEquals(
                2, number("SELECT remaining FROM charge_coupon_campaign WHERE id=?", campaign));
        List<Long> contenders =
                db.queryForList(
                        "SELECT id FROM charge_owner WHERE phone IN ('13912000002','13912000003') ORDER BY id", Long.class);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<String>> repeated = new ArrayList<>();
            for (int attempt = 0; attempt < 8; attempt++)
                repeated.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    return campaigns.claim(ownerId, campaign).couponNo;
                                }));
            start.countDown();
            Set<String> coupons = new HashSet<>();
            for (Future<String> result : repeated) coupons.add(result.get(10, TimeUnit.SECONDS));
            assertEquals(1, coupons.size());
            CountDownLatch last = new CountDownLatch(1);
            List<Future<Boolean>> race = new ArrayList<>();
            for (Long contender : contenders)
                race.add(
                        pool.submit(
                                () -> {
                                    last.await();
                                    try {
                                        campaigns.claim(contender, campaign);
                                        return true;
                                    } catch (AdminProblem problem) {
                                        assertEquals("COUPON_UNAVAILABLE", problem.code);
                                        return false;
                                    }
                                }));
            last.countDown();
            assertNotEquals(
                    race.get(0).get(10, TimeUnit.SECONDS), race.get(1).get(10, TimeUnit.SECONDS));
            assertEquals(
                    2,
                    number(
                            "SELECT COUNT(*) FROM charge_owner_coupon WHERE campaign_id=?",
                            campaign));
            assertEquals(
                    0, number("SELECT remaining FROM charge_coupon_campaign WHERE id=?", campaign));
        } finally {
            pool.shutdownNow();
        }
    }
}
