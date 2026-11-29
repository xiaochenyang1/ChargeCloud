package com.starcharge.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:pricing;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password="})
@AutoConfigureMockMvc
@Sql({"classpath:fixtures/demo.sql", "classpath:fixtures/demo_admin.sql", "classpath:fixtures/demo_equipment.sql"})
class StationPricingTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @MockBean Clock clock;
    private String owner, station, rules, scan;

    @BeforeEach void setUp() throws Exception {
        db.update("DELETE FROM charge_price_rule");
        when(clock.getZone()).thenReturn(ZONE);
        at("2026-12-30T21:59:59");
        owner = login("demo_admin_a", "DemoA-Local-2026");
        station = "/api/v1/admin/stations/" + db.queryForObject("SELECT station_id FROM charge_device WHERE device_code='DEMO_A-PILE-01'", Long.class);
        rules = station + "/price-rules";
        scan = "/api/v1/scan/guns/" + db.queryForObject("SELECT qr_token FROM charge_gun g JOIN charge_device d ON d.id=g.device_id WHERE d.device_code='DEMO_A-PILE-01'", String.class);
    }

    private void at(String localTime) { when(clock.instant()).thenReturn(LocalDateTime.parse(localTime).atZone(ZONE).toInstant()); }

    private JsonNode call(MockHttpServletRequestBuilder req, String actor, JsonNode body, int expected) throws Exception {
        if (actor != null) req.header("Authorization", "Bearer " + actor);
        if (body != null) req.contentType("application/json").content(body.toString());
        return json.readTree(http.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private String login(String username, String password) throws Exception {
        return call(post("/api/v1/admin/login"), null, json.createObjectNode().put("username", username).put("password", password), 200)
                .get("accessToken").asText();
    }

    private ObjectNode period(String start, String band, String electricity) {
        return json.createObjectNode().put("startTime", start).put("band", band)
                .put("electricityRate", new BigDecimal(electricity)).put("serviceRate", new BigDecimal("0.30"));
    }

    private ObjectNode draft(ObjectNode... periods) {
        ObjectNode body = json.createObjectNode().put("name", "站点费率");
        for (ObjectNode p : periods) body.withArray("periods").add(p);
        return body;
    }

    private String createDraft(ObjectNode body) throws Exception {
        return rules + "/" + call(post(rules), owner, body, 200).get("id").asText();
    }

    private JsonNode publish(String rule, int revision, String time, int status) throws Exception {
        return call(post(rule + "/publication").param("revision", String.valueOf(revision)), owner,
                json.createObjectNode().put("effectiveAt", time), status);
    }

    private void expectQuote(String time, int version, String band, String electricity, String service) throws Exception {
        at(time);
        JsonNode p = call(get(scan), null, null, 200).get("currentPrice");
        assertEquals(p, call(get(station.replace("/admin/", "/") + "/current-price"), null, null, 200));
        assertEquals(version, p.get("versionNo").asInt());
        assertEquals(time, p.get("quotedAt").asText());
        assertEquals(band, p.get("band").asText());
        assertEquals(0, new BigDecimal(electricity).compareTo(p.get("electricityRate").decimalValue()));
        assertEquals(0, new BigDecimal(service).compareTo(p.get("serviceRate").decimalValue()));
    }

    @Test void selectsVersionAndPeriodAtExactBoundariesAndPreservesPublishedPrices() throws Exception {
        ObjectNode standard = draft(period("22:00", "VALLEY", "0.50"), period("00:00", "PEAK", "1.00"),
                period("00:00", "FLAT", "0").put("specialDate", "2027-01-01").put("serviceRate", 0));
        String first = createDraft(standard);
        assertTrue(call(get(scan), null, null, 200).get("currentPrice").isNull());
        assertEquals("ACTIVE", publish(first, 1, null, 200).get("state").asText());
        expectQuote("2026-12-30T21:59:59", 1, "PEAK", "1", "0.3");
        expectQuote("2026-12-30T22:00:00", 1, "VALLEY", "0.50", "0.3");
        String second = createDraft(draft(period("00:00", "FLAT", "0.7654")));
        String switchAt = "2027-01-02T10:20:30";
        assertEquals("SCHEDULED", publish(second, 1, switchAt, 200).get("state").asText());
        String third = createDraft(standard);
        publish(third, 1, switchAt, 409);
        expectQuote("2027-01-01T00:00:00", 1, "FLAT", "0", "0");
        expectQuote("2027-01-01T23:59:59", 1, "FLAT", "0", "0");
        expectQuote("2027-01-02T00:00:00", 1, "PEAK", "1", "0.3");
        expectQuote("2027-01-02T10:20:29", 1, "PEAK", "1", "0.3");
        expectQuote(switchAt, 2, "FLAT", "0.7654", "0.3");
        call(put(first).param("revision", "1"), owner, standard, 409);
        call(delete(second).param("revision", "1"), owner, null, 409);
        publish(second, 1, null, 409);
        JsonNode history = call(get(first), owner, null, 200);
        assertEquals("SUPERSEDED", history.at("/version/state").asText());
        assertEquals(3, history.get("periods").size());
        assertEquals("DRAFT", call(get(third), owner, null, 200).at("/version/state").asText());
        JsonNode page = call(get(rules).param("size", "1"), owner, null, 200);
        JsonNode next = call(get(rules).param("size", "1").param("beforeId", page.get("nextBeforeId").asText()), owner, null, 200);
        assertEquals(2, next.at("/items/0/versionNo").asInt());
    }

    @Test void validatesCompleteDayCoverageRatesAndOptimisticDraftRevision() throws Exception {
        ObjectNode zero = period("00:00", "FLAT", "1");
        ObjectNode valid = draft(zero);
        String rule = createDraft(valid);
        call(post(rules), owner, draft(period("08:00", "FLAT", "1")), 400);
        call(post(rules), owner, draft(zero, zero), 400);
        call(post(rules), owner, draft(zero, period("08:00", "FLAT", "1").put("specialDate", "2027-01-01")), 400);
        call(post(rules), owner, draft(zero.deepCopy().put("specialDate", "2027-01-01")), 400);
        call(post(rules), owner, draft(zero.deepCopy().put("specialDate", "2027-02-30")), 400);
        call(post(rules), owner, draft(period("00:00", "FLAT", "0.12345")), 400);
        call(post(rules), owner, draft(zero.deepCopy().put("serviceRate", -1)), 400);
        call(post(rules), owner, draft(period("24:00", "FLAT", "1")), 400);
        call(post(rules), owner, draft((ObjectNode) null), 400);
        publish(rule, 1, "2026-12-30T21:59:58", 400);
        assertEquals(2, call(put(rule).param("revision", "1"), owner, valid.put("name", "第二稿"), 200).get("revision").asInt());
        call(put(rule).param("revision", "1"), owner, valid, 409);
        publish(rule, 1, null, 409);
        call(delete(rule).param("revision", "1"), owner, null, 409);
        call(delete(rule).param("revision", "2"), owner, null, 200);
        call(get(rule), owner, null, 404);
        assertEquals(0, (int) db.queryForObject("SELECT COUNT(*) FROM charge_price_period", Integer.class));
    }

    @Test void directoryPricesRespectPublicVisibilityEvenWhenThereIsNoPublishedRate() throws Exception {
        String publicPrice = station.replace("/admin/", "/") + "/current-price";
        assertTrue(call(get(publicPrice), null, null, 200).isNull());
        call(put(station + "/publication"), owner, json.createObjectNode().put("published", false), 200);
        call(get(publicPrice), null, null, 404);
        call(put(station + "/publication"), owner, json.createObjectNode().put("published", true), 200);
        db.update("UPDATE charge_station SET operating_status='CLOSED' WHERE id=(SELECT station_id FROM charge_device WHERE device_code='DEMO_A-PILE-01')");
        try { call(get(publicPrice), null, null, 404); }
        finally { db.update("UPDATE charge_station SET operating_status='OPEN' WHERE id=(SELECT station_id FROM charge_device WHERE device_code='DEMO_A-PILE-01')"); }
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE tenant_code='DEMO_A'");
        try { call(get(publicPrice), null, null, 404); }
        finally { db.update("UPDATE operator_tenant SET enabled=TRUE WHERE tenant_code='DEMO_A'"); }
    }

    @Test void scopesReadsAndMutationsToAuthorizedStationAndOperator() throws Exception {
        String bob = login("demo_admin_b", "DemoB-Local-2026");
        ObjectNode body = draft(period("00:00", "FLAT", "1"));
        String rule = createDraft(body);
        call(get(rules), null, null, 401);
        call(get(rule), bob, null, 404);
        String bStation = call(get("/api/v1/admin/stations"), bob, null, 200).at("/items/0/id").asText();
        String wrongParent = "/api/v1/admin/stations/" + bStation + "/price-rules" + rule.substring(rule.lastIndexOf('/'));
        call(get(wrongParent), bob, null, 404);
        call(post(wrongParent + "/publication").param("revision", "1"), bob, json.createObjectNode(), 404);
        ObjectNode member = json.createObjectNode().put("username", "pricing_chief").put("password", "Chief-Local-88");
        call(post(station + "/managers"), owner, member, 200);
        String chief = login("pricing_chief", "Chief-Local-88");
        call(get(rules), chief, null, 200);
        call(get(rule), chief, null, 200);
        call(post(rules), chief, body, 404);
        call(put(rule).param("revision", "1"), chief, body, 404);
        call(delete(rule).param("revision", "1"), chief, null, 404);
        call(post(rule + "/publication").param("revision", "1"), chief, json.createObjectNode(), 404);
        call(delete(station + "/managers/pricing_chief"), owner, null, 200);
        call(get(rule), chief, null, 404);
    }
}
