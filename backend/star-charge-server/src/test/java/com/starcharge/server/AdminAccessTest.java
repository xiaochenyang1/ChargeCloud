package com.starcharge.server;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.jdbc.JdbcTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:adminaccess;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa", "spring.datasource.password=",
    "starcharge.admin-jwt-secret=YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY="
})
@AutoConfigureMockMvc
class AdminAccessTest {
    private static final String LOGIN = "/api/v1/admin/login";
    private static final String STATIONS = "/api/v1/admin/stations";
    @Autowired private MockMvc http;
    @Autowired private JdbcTemplate db;
    @Autowired private DataSource source;
    @Autowired private ObjectMapper json;
    private long a, b, draft;

    @BeforeEach
    void seed() {
        JdbcTestUtils.deleteFromTables(db, "sys_operation_log", "sys_login_log", "sys_admin_station",
                "sys_admin_role", "sys_admin_tenant", "sys_admin", "charge_station", "operator_tenant");
        importDemo();
        a = stationId("DEMO_A", "S01");
        draft = stationId("DEMO_A", "DRAFT");
        b = stationId("DEMO_B", "S01");
    }

    private void importDemo() {
        ResourceDatabasePopulator seed = new ResourceDatabasePopulator(
                new ClassPathResource("fixtures/demo.sql"), new ClassPathResource("fixtures/demo_admin.sql"));
        seed.setSqlScriptEncoding("UTF-8");
        seed.execute(source);
    }

    private long stationId(String tenant, String code) {
        return db.queryForObject("SELECT s.id FROM charge_station s JOIN operator_tenant t ON t.id=s.tenant_id " +
                "WHERE t.tenant_code=? AND s.station_code=?", Long.class, tenant, code);
    }

    private ResultActions login(String user, String password) throws Exception {
        String body = json.createObjectNode().put("username", user).put("password", password).toString();
        return http.perform(post(LOGIN).contentType("application/json").content(body));
    }

    private String bearer(String user, String password) throws Exception {
        byte[] body = login(user, password).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.data.expiresIn").value(3600)).andReturn().getResponse().getContentAsByteArray();
        return "Bearer " + json.readTree(body).at("/data/accessToken").asText();
    }

    private ResultActions publication(long id, boolean published, String auth) throws Exception {
        return http.perform(put(STATIONS + "/" + id + "/publication").header("Authorization", auth)
                .contentType("application/json").content("{\"published\":" + published + "}"));
    }

    @Test
    void operatorsReadAndManageOnlyTheirOwnStations() throws Exception {
        importDemo();
        assertEquals(2, JdbcTestUtils.countRowsInTable(db, "sys_admin_role"));
        String alice = bearer("demo_admin_a", "DemoA-Local-2026");
        String bob = bearer("demo_admin_b", "DemoB-Local-2026");
        http.perform(get(STATIONS).header("Authorization", alice)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(2)));
        http.perform(get(STATIONS).param("size", "1").header("Authorization", alice))
                .andExpect(jsonPath("$.data.nextAfterId").value(Long.toString(a)));
        http.perform(get(STATIONS).param("afterId", Long.toString(a)).header("Authorization", alice))
                .andExpect(jsonPath("$.data.items[0].id").value(Long.toString(draft)));
        http.perform(get(STATIONS).header("Authorization", bob)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].id").value(Long.toString(b)));
        http.perform(get(STATIONS + "/" + b).header("Authorization", alice)).andExpect(status().isNotFound());
        http.perform(get(STATIONS + "/" + a).header("Authorization", bob)).andExpect(status().isNotFound());
        publication(b, false, alice).andExpect(status().isNotFound());
        assertTrue(db.queryForObject("SELECT published FROM charge_station WHERE id=?", Boolean.class, b));
        publication(draft, true, alice).andExpect(status().isOk()).andExpect(jsonPath("$.data.published").value(true));
        publication(draft, true, alice).andExpect(status().isOk());
        assertEquals(1, JdbcTestUtils.countRowsInTable(db, "sys_operation_log"));
        http.perform(get("/api/v1/stations")).andExpect(jsonPath("$.data.items", hasSize(3)));
        publication(draft, false, alice).andExpect(status().isOk());
        http.perform(get("/api/v1/stations")).andExpect(jsonPath("$.data.items", hasSize(2)));
    }

    @Test
    void liveGrantsLimitStationManagersAndDisabledAccounts() throws Exception {
        String token = bearer("demo_admin_a", "DemoA-Local-2026");
        long admin = db.queryForObject("SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        db.update("UPDATE sys_admin_role SET role_id=(SELECT id FROM sys_role WHERE role_code='STATION_MANAGER') " +
                "WHERE admin_id=?", admin);
        db.update("INSERT INTO sys_admin_station (admin_id, tenant_id, station_id) " +
                "SELECT ?, tenant_id, id FROM charge_station WHERE id=?", admin, draft);
        http.perform(get(STATIONS).header("Authorization", token)).andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].id").value(Long.toString(draft)));
        publication(draft, true, token).andExpect(status().isNotFound());
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE tenant_code='DEMO_A'");
        http.perform(get(STATIONS).header("Authorization", token)).andExpect(jsonPath("$.data.items", hasSize(0)));
        db.update("UPDATE sys_admin SET enabled=FALSE WHERE id=?", admin);
        http.perform(get(STATIONS).header("Authorization", token)).andExpect(status().isUnauthorized());
    }

    @Test
    void fiveFailuresLockAccountUntilCooldownExpires() throws Exception {
        for (int i = 0; i < 5; i++) {
            login("demo_admin_a", "wrong").andExpect(status().isUnauthorized());
        }
        login("demo_admin_a", "DemoA-Local-2026").andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("LOGIN_FAILED"));
        db.update("UPDATE sys_admin SET locked_until=? WHERE username='demo_admin_a'",
                java.sql.Timestamp.from(Instant.now().minusSeconds(60)));
        login("demo_admin_a", "DemoA-Local-2026").andExpect(status().isOk());
        assertEquals(0, db.queryForObject("SELECT failed_attempts FROM sys_admin WHERE username='demo_admin_a'",
                Integer.class).intValue());
        assertEquals(7, JdbcTestUtils.countRowsInTable(db, "sys_login_log"));
    }

    @Test
    void adminApiRequiresValidUnexpiredTokenAndValidBody() throws Exception {
        http.perform(get(STATIONS)).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
        http.perform(get(STATIONS).header("Authorization", "Bearer invalid")).andExpect(status().isUnauthorized());
        long id = db.queryForObject("SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        byte[] key = Base64.getDecoder().decode("YWJjZGVmZ2hpamtsbW5vcHFyc3R1dnd4eXoxMjM0NTY=");
        String expired = JWT.create().withSubject(Long.toString(id)).withIssuer("star-charge-server")
                .withAudience("star-charge-admin").withExpiresAt(Date.from(Instant.now().minusSeconds(60)))
                .sign(Algorithm.HMAC256(key));
        http.perform(get(STATIONS).header("Authorization", "Bearer " + expired)).andExpect(status().isUnauthorized());
        login("", "").andExpect(status().isBadRequest());
        String auth = bearer("demo_admin_a", "DemoA-Local-2026");
        http.perform(put(STATIONS + "/" + a + "/publication").header("Authorization", auth)
                .contentType("application/json").content("{}")).andExpect(status().isBadRequest());
    }

    @Test
    void exportsTheRealOpenApiContractForApifox() throws Exception {
        byte[] body = http.perform(get("http://localhost:8080/v3/api-docs")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        JsonNode spec = json.readTree(body);
        assertTrue(spec.path("openapi").asText().startsWith("3."));
        assertEquals("bearer", spec.at("/components/securitySchemes/adminBearer/scheme").asText());
        JsonNode paths = spec.get("paths");
        JsonNode points = paths.get("/api/v1/owners/points").get("get");
        assertTrue(points.at("/security/0").has("ownerBearer"));
        assertTrue(points.path("responses").has("401"));
        assertEquals("string", spec.at("/components/schemas/PointAccount/properties/balance/type").asText());
        assertEquals("string", spec.at("/components/schemas/PointEntry/properties/delta/type").asText());
        assertEquals("integer", spec.at("/components/schemas/PointEntry/properties/ruleVersion/type").asText());
        assertTrue(spec.at("/components/schemas/PointEntry/properties/ruleVersion/nullable").asBoolean());
        assertTrue(spec.at("/components/schemas/PointEntry/properties/kind/enum").toString().contains("MEMBERSHIP_GIFT"));
        assertEquals(1000000, spec.at("/components/schemas/NewMemberPlan/properties/giftPoints/maximum").asInt());
        assertEquals("integer", spec.at("/components/schemas/MemberPurchase/properties/giftPoints/type").asText());
        assertTrue(
                spec.at("/components/schemas/NewMemberPlan/properties/giftCoupon")
                        .toString()
                        .contains("GiftCouponTerms"));
        assertTrue(
                spec.at("/components/schemas/MemberPurchase/properties/giftCoupon")
                        .toString()
                        .contains("GiftCoupon"));
        assertTrue(
                spec.at("/components/schemas/Coupon/properties/sourceKind/enum")
                        .toString()
                        .contains("MEMBERSHIP"));
        assertTrue(
                paths.get("/api/v1/owners/coupons")
                        .at("/get/parameters")
                        .toString()
                        .contains("membershipPurchaseNo"));
        JsonNode ruleRoutes = paths.get("/api/v1/admin/operators/{tenantId}/point-rules");
        JsonNode growthRules = paths.get("/api/v1/admin/operators/{tenantId}/growth-rules");
        assertTrue(growthRules.at("/get/security/0").has("adminBearer"));
        assertTrue(growthRules.at("/put/security/0").has("adminBearer"));
        assertTrue(growthRules.at("/put/responses").has("409"));
        assertTrue(paths.get("/api/v1/owners/growth").at("/get/security/0").has("ownerBearer"));
        JsonNode progress = paths.get("/api/v1/owners/membership-levels").get("get");
        JsonNode directory = paths.get("/api/v1/admin/operators/{tenantId}/members").get("get");
        assertTrue(directory.at("/security/0").has("adminBearer"));
        assertTrue(directory.path("responses").has("404"));
        assertTrue(directory.path("responses").has("409"));
        JsonNode spending =
                paths.get("/api/v1/admin/operators/{tenantId}/members/{ownerId}/spending")
                        .get("get");
        assertTrue(spending.at("/security/0").has("adminBearer"));
        assertTrue(spending.path("responses").has("401"));
        assertTrue(spending.path("responses").has("404"));
        JsonNode amounts = spec.at("/components/schemas/MemberSpending/properties");
        assertEquals("string", amounts.at("/chargingPaid/type").asText());
        assertEquals("string", amounts.at("/membershipPaid/type").asText());
        assertEquals("#/components/schemas/WalletTotals", amounts.at("/summary/$ref").asText());
        assertEquals(
                "string",
                spec.at("/components/schemas/DirectoryMember/properties/balance/type").asText());
        assertTrue(
                spec.at("/components/schemas/DirectoryMember/properties/levelRank/nullable")
                        .asBoolean());
        assertFalse(spec.at("/components/schemas/DirectoryMember/properties").has("phone"));
        assertTrue(progress.at("/security/0").has("ownerBearer"));
        assertTrue(progress.path("responses").has("401"));
        assertEquals(
                "string",
                spec.at("/components/schemas/LevelProgress/properties/balance/type").asText());
        assertEquals(
                "#/components/schemas/LevelUpgrade",
                spec.at("/components/schemas/LevelProgress/properties/nextLevel/$ref").asText());
        assertTrue(spec.at("/components/schemas/LevelUpgrade/nullable").asBoolean());
        assertEquals(
                "string",
                spec.at("/components/schemas/LevelUpgrade/properties/remainingGrowth/type")
                        .asText());
        assertEquals(
                100,
                spec.at("/components/schemas/PublishGrowthRule/properties/growthPerYuan/maximum")
                        .asInt());
        assertEquals(
                "string",
                spec.at("/components/schemas/GrowthAccount/properties/balance/type").asText());
        assertEquals(
                "string",
                spec.at("/components/schemas/GrowthEntry/properties/delta/type").asText());
        JsonNode levelRoutes = paths.get("/api/v1/admin/operators/{tenantId}/membership-levels");
        assertTrue(levelRoutes.at("/get/security/0").has("adminBearer"));
        assertTrue(levelRoutes.at("/put/security/0").has("adminBearer"));
        assertTrue(levelRoutes.at("/put/responses").has("409"));
        assertFalse(paths.get("/api/v1/membership-levels").get("get").has("security"));
        assertEquals(
                20,
                spec.at("/components/schemas/PublishLevels/properties/levels/maxItems").asInt());
        assertEquals(
                "integer",
                spec.at("/components/schemas/LevelInput/properties/minGrowth/type").asText());
        assertEquals(
                "#/components/schemas/LevelDefinition",
                spec.at("/components/schemas/LevelGuide/properties/levels/items/$ref").asText());
        assertTrue(ruleRoutes.at("/get/security/0").has("adminBearer"));
        assertTrue(ruleRoutes.at("/post/responses").has("409"));
        assertEquals(100, spec.at("/components/schemas/PublishPointRule/properties/pointsPerYuan/maximum").asInt());
        assertTrue(paths.has("/api/v1/admin/operators"));
        JsonNode claim = paths.get("/api/v1/owners/coupon-campaigns/{campaignId}/claim").get("post");
        assertTrue(claim.at("/security/0").has("ownerBearer"));
        assertFalse(claim.has("requestBody"));
        assertTrue(claim.path("responses").has("401") && claim.path("responses").has("404") && claim.path("responses").has("409"));
        assertTrue(paths.get("/api/v1/admin/stations/{stationId}/coupon-campaigns").at("/post/security/0").has("adminBearer"));
        JsonNode configureBenefit = paths.get("/api/v1/admin/stations/{stationId}/coupon-campaigns/{campaignId}/level-benefit").get("put");
        assertTrue(configureBenefit.at("/security/0").has("adminBearer"));
        assertTrue(configureBenefit.path("responses").has("409"));
        JsonNode ownerBenefits = paths.get("/api/v1/owners/operators/{tenantId}/level-benefits").get("get");
        assertTrue(ownerBenefits.at("/security/0").has("ownerBearer"));
        assertTrue(ownerBenefits.path("responses").has("400"));
        String alarms = "/api/v1/admin/stations/{stationId}/device-alarms";
        assertTrue(paths.get(alarms).at("/get/security/0").has("adminBearer"));
        assertTrue(paths.get(alarms + "/{alarmId}").at("/get/responses").has("404"));
        assertTrue(paths.get(alarms + "/{alarmId}/actions").at("/post/security/0").has("adminBearer"));
        assertTrue(paths.get(alarms + "/{alarmId}/actions").at("/post/responses").has("409"));
        String tickets = "/api/v1/admin/stations/{stationId}/fault-tickets";
        assertTrue(paths.get(tickets).at("/get/security/0").has("adminBearer"));
        assertTrue(paths.get(tickets).at("/post/security/0").has("adminBearer"));
        assertTrue(paths.get(tickets + "/{ticketId}").at("/get/responses").has("404"));
        JsonNode ticketActions = paths.get(tickets + "/{ticketId}/actions").get("post");
        assertTrue(ticketActions.at("/security/0").has("adminBearer"));
        assertTrue(ticketActions.get("responses").has("403"));
        assertTrue(ticketActions.get("responses").has("409"));
        assertTrue(spec.at("/components/schemas/AlarmDetail/properties/faultTicketId/nullable").asBoolean());
        String operations = "/api/v1/admin/stations/{stationId}/operations";
        assertTrue(paths.get(operations).at("/get/security/0").has("adminBearer"));
        assertTrue(paths.get(operations + "/export").at("/get/security/0").has("adminBearer"));
        assertEquals("string", spec.at("/components/schemas/OperationsFigures/properties/paidAmount/type").asText());
        String operatorOperations = "/api/v1/admin/operators/{tenantId}/operations";
        for (String path : Arrays.asList(operatorOperations, operatorOperations + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("运营商运营统计", operation.at("/tags/0").asText());
        }
        assertEquals("string", spec.at("/components/schemas/RankedStation/properties/netAmount/type").asText());
        String utilization = "/api/v1/admin/stations/{stationId}/device-utilization";
        for (String path : Arrays.asList(utilization, utilization + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("站点设备利用率", operation.at("/tags/0").asText());
        }
        assertTrue(spec.at("/components/schemas/UtilizationFigures/properties/utilizationPercent/nullable").asBoolean());
        String tariff = "/api/v1/admin/stations/{stationId}/tariff-analysis";
        for (String path : Arrays.asList(tariff, tariff + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("站点峰谷时段分析", operation.at("/tags/0").asText());
        }
        assertEquals("string", spec.at("/components/schemas/TariffFigures/properties/grossAmount/type").asText());
        String couponAnalysis = "/api/v1/admin/stations/{stationId}/coupon-analysis";
        for (String path : Arrays.asList(couponAnalysis, couponAnalysis + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("站点优惠券使用分析", operation.at("/tags/0").asText());
        }
        assertEquals("string", spec.at("/components/schemas/CouponFigures/properties/discountAmount/type").asText());
        assertTrue(spec.at("/components/schemas/CouponFigures/properties/issuedRedemptionPercent/nullable").asBoolean());
        String conversion = "/api/v1/admin/operators/{tenantId}/member-conversion";
        for (String path : Arrays.asList(conversion, conversion + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("运营商会员转化分析", operation.at("/tags/0").asText());
        }
        JsonNode rate = spec.at("/components/schemas/MemberConversionFigures/properties/conversionPercent");
        assertEquals("string", rate.path("type").asText());
        assertTrue(rate.path("nullable").asBoolean());
        String customerGrowth = "/api/v1/admin/operators/{tenantId}/customer-growth";
        for (String path : Arrays.asList(customerGrowth, customerGrowth + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("运营商用户增长分析", operation.at("/tags/0").asText());
        }
        assertEquals("integer", spec.at("/components/schemas/CustomerGrowthFigures/properties/newlyRegisteredFirstTimeOwners/type").asText());
        String faultStatistics = "/api/v1/admin/stations/{stationId}/fault-statistics";
        for (String path : Arrays.asList(faultStatistics, faultStatistics + "/export")) {
            JsonNode operation = paths.get(path).get("get");
            assertTrue(operation.at("/security/0").has("adminBearer"));
            assertTrue(operation.path("responses").has("404"));
            assertEquals("站点设备故障统计", operation.at("/tags/0").asText());
        }
        assertEquals("integer", spec.at("/components/schemas/FaultFigures/properties/verifiedTimeouts/type").asText());
        String accounts = "/api/v1/admin/operators/{tenantId}/admin-accounts";
        for (String path : Arrays.asList(accounts, accounts + "/{adminId}", accounts + "/{adminId}/status", accounts + "/{adminId}/password")) {
            for (JsonNode operation : paths.get(path)) {
                assertTrue(operation.at("/security/0").has("adminBearer"));
                assertTrue(operation.path("responses").has("404"));
                assertEquals("后台管理员管理", operation.at("/tags/0").asText());
            }
        }
        assertTrue(spec.at("/components/schemas/ResetStationAccountPassword/properties/password/writeOnly").asBoolean());
        assertFalse(spec.at("/components/schemas/OperatorAccount/properties").has("password"));
        JsonNode audit = paths.get("/api/v1/admin/operators/{tenantId}/operation-audit").get("get");
        assertTrue(audit.at("/security/0").has("adminBearer"));
        assertTrue(audit.path("responses").has("404"));
        assertEquals("运营商操作审计", audit.at("/tags/0").asText());
        assertEquals("date-time", spec.at("/components/schemas/OperationAuditEntry/properties/createdAt/format").asText());
        JsonNode loginAudit = paths.get("/api/v1/admin/operators/{tenantId}/login-audit").get("get");
        assertTrue(loginAudit.at("/security/0").has("adminBearer"));
        assertTrue(loginAudit.path("responses").has("404"));
        assertEquals("运营商登录审计", loginAudit.at("/tags/0").asText());
        assertEquals("date-time", spec.at("/components/schemas/LoginAuditEntry/properties/createdAt/format").asText());
        assertEquals("boolean", spec.at("/components/schemas/LoginAuditEntry/properties/success/type").asText());
        JsonNode requestAudit = paths.get("/api/v1/admin/operators/{tenantId}/request-audit").get("get");
        assertTrue(requestAudit.at("/security/0").has("adminBearer"));
        assertTrue(requestAudit.path("responses").has("404"));
        assertEquals("运营商接口访问与异常日志", requestAudit.at("/tags/0").asText());
        assertEquals("date-time", spec.at("/components/schemas/RequestAuditEntry/properties/createdAt/format").asText());
        JsonNode deviceLogs = paths.get("/api/v1/admin/stations/{stationId}/device-operation-logs");
        assertEquals(1, deviceLogs.size());
        assertTrue(deviceLogs.at("/get/security/0").has("adminBearer"));
        assertTrue(deviceLogs.at("/get/responses").has("404"));
        assertEquals("站点设备操作日志", deviceLogs.at("/get/tags/0").asText());
        JsonNode deviceEntry = spec.at("/components/schemas/DeviceOperationEntry/properties");
        assertTrue(deviceEntry.at("/stopCompletedAt/nullable").asBoolean());
        assertEquals("date-time", deviceEntry.at("/lastReceiptAt/format").asText());
        assertFalse(deviceEntry.has("evidence"));
        JsonNode runtime = paths.get("/api/v1/admin/stations/{stationId}/devices/{deviceId}/runtime-history");
        assertEquals(1, runtime.size());
        assertTrue(runtime.at("/get/security/0").has("adminBearer"));
        assertTrue(runtime.at("/get/responses").has("404"));
        assertEquals("站点设备运行历史", runtime.at("/get/tags/0").asText());
        JsonNode runtimeEvent = spec.at("/components/schemas/RuntimeEvent/properties");
        assertEquals("date-time", runtimeEvent.at("/occurredAt/format").asText());
        assertEquals("#/components/schemas/RuntimeMeter", runtimeEvent.at("/meter/$ref").asText());
        assertTrue(spec.at("/components/schemas/RuntimeMeter/nullable").asBoolean());
        assertFalse(runtimeEvent.has("sourceId"));
        JsonNode maintenance = paths.get("/api/v1/admin/stations/{stationId}/devices/{deviceId}/maintenance").get("put");
        assertTrue(maintenance.at("/security/0").has("adminBearer"));
        assertTrue(maintenance.path("responses").has("404"));
        assertEquals("enabled", spec.at("/components/schemas/DeviceMaintenance/required/0").asText());
        for (String model : Arrays.asList("Device", "ScannedGun")) {
            assertEquals("boolean", spec.at("/components/schemas/" + model + "/properties/maintenanceEnabled/type").asText());
        }
        for (String schema : Arrays.asList("Issue", "PublishCouponCampaign")) {
            JsonNode benefit = spec.at("/components/schemas/" + schema + "/properties");
            assertEquals("FIXED", benefit.at("/couponType/default").asText());
            assertEquals("integer", benefit.at("/payPercent/type").asText());
            assertEquals(1, benefit.at("/payPercent/minimum").asInt());
            assertEquals(99, benefit.at("/payPercent/maximum").asInt());
            assertTrue(benefit.at("/amount/nullable").asBoolean());
        }
        String finance = "/api/v1/admin/operators/{tenantId}/reconciliation/{day}";
        assertEquals("binary", paths.get(finance + "/statement").at("/post/requestBody/content/multipart~1form-data/schema/properties/file/format").asText());
        assertEquals("string", spec.at("/components/schemas/Totals/properties/net/type").asText());
        assertTrue(spec.at("/components/schemas/CashFlow/nullable").asBoolean());
        assertTrue(paths.get("/api/v1/admin/me").at("/get/security/0").has("adminBearer"));
        assertFalse(paths.get(LOGIN).get("post").has("security"));
        assertFalse(paths.get("/api/v1/stations").get("get").has("security"));
        JsonNode stationDetail = paths.get("/api/v1/stations/{stationId}/details").get("get");
        assertFalse(stationDetail.has("security"));
        assertTrue(stationDetail.path("responses").has("404"));
        assertEquals("#/components/schemas/ApiResponsePublicStationDetail",
                stationDetail.at("/responses/200/content/application~1json/schema/$ref").asText());
        assertFalse(spec.has("security"));
        assertTrue(paths.get(STATIONS).at("/get/security/0").has("adminBearer"));
        assertTrue(paths.get(STATIONS + "/{id}").at("/get/security/0").has("adminBearer"));
        assertTrue(paths.get(STATIONS + "/{id}/publication").at("/put/security/0").has("adminBearer"));
        assertTrue(paths.get(LOGIN).at("/post/responses").has("401"));
        assertTrue(paths.get(STATIONS + "/{id}").at("/get/responses").has("404"));
        assertTrue(paths.get(STATIONS + "/{id}/publication").at("/put/responses").has("401"));
        for (JsonNode path : paths) {
            for (JsonNode operation : path) {
                String operationId = operation.path("operationId").asText();
                assertTrue(operation.path("summary").asText().matches(".*[\\p{IsHan}].*"), operationId);
                JsonNode tags = operation.path("tags");
                assertTrue(tags.isArray() && tags.size() > 0, operationId);
                for (JsonNode tag : tags) {
                    assertTrue(tag.asText().matches(".*[\\p{IsHan}].*"), operationId);
                }
                if (Arrays.asList("exportFinancialReport", "exportStationOperations", "exportOperatorOperations", "exportStationUtilization",
                        "exportStationTariffAnalysis", "exportStationCouponAnalysis", "exportOperatorMemberConversion",
                        "exportOperatorCustomerGrowth", "exportStationFaultStatistics", "exportAdminChargingOrders").contains(operationId)) {
                    JsonNode binary = operation.at("/responses/200/content").path(com.starcharge.server.admin.FinancialReportController.XLSX).path("schema");
                    assertEquals("string", binary.path("type").asText());
                    assertEquals("binary", binary.path("format").asText());
                    continue;
                }
                String responseType = "alipayNotification".equals(operationId) ? "text/plain" : "application/json";
                assertTrue(operation.at("/responses/200/content").has(responseType),
                        operation.path("operationId").asText());
            }
        }
        Path output = Paths.get("target", "openapi.json");
        Files.createDirectories(output.getParent());
        json.writerWithDefaultPrettyPrinter().writeValue(output.toFile(), spec);
    }
}
