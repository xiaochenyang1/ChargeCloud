package com.starcharge.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:equipment;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password="})
@AutoConfigureMockMvc
@Sql({"classpath:fixtures/demo.sql", "classpath:fixtures/demo_admin.sql"})
class EquipmentRegistryTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    private String owner, station, devices;

    private JsonNode call(MockHttpServletRequestBuilder req, String token, ObjectNode body, int expected) throws Exception {
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.contentType("application/json").content(body.toString());
        return json.readTree(http.perform(req).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private String login(String username, String password) throws Exception {
        ObjectNode body = json.createObjectNode().put("username", username).put("password", password);
        return call(post("/api/v1/admin/login"), null, body, 200).get("accessToken").asText();
    }

    @BeforeEach void setUp() throws Exception {
        owner = login("demo_admin_a", "DemoA-Local-2026");
        station = "/api/v1/admin/stations/" + db.queryForObject("SELECT s.id FROM charge_station s JOIN operator_tenant t ON " +
                "t.id=s.tenant_id WHERE t.tenant_code='DEMO_A' AND s.station_code='S01'", Long.class);
        devices = station + "/devices";
    }

    private ObjectNode device(String code) { return json.createObjectNode().put("deviceCode", code).put("name", "一号桩"); }
    private ObjectNode gun(String number) { return json.createObjectNode().put("gunNo", number).put("connectorType", "DC").put("maxPowerKw", 60); }

    @Test
    @Sql({"classpath:fixtures/demo.sql", "classpath:fixtures/demo_admin.sql", "classpath:fixtures/demo_equipment.sql", "classpath:fixtures/demo_equipment.sql"})
    void repeatedFixtureCreatesOneGunPerDemoDevice() {
        String fixtureGuns = " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id " +
                "WHERE d.device_code IN ('DEMO_A-PILE-01','DEMO_B-PILE-01')";
        assertEquals(2, (int) db.queryForObject("SELECT COUNT(*)" + fixtureGuns, Integer.class));
        assertEquals(2, (int) db.queryForObject("SELECT COUNT(DISTINCT g.qr_token)" + fixtureGuns, Integer.class));
    }

    @Test void registersUniqueAssetsAndKeepsQrBindingOnEdit() throws Exception {
        JsonNode d = call(post(devices), owner, device("d-one"), 200);
        assertEquals("OFFLINE", d.path("connectionStatus").asText());
        String resource = devices + "/" + d.path("id").asText();
        assertEquals("D-ONE", call(get(resource), owner, null, 200).path("deviceCode").asText());
        call(post(devices), owner, device("D-ONE"), 409);
        call(post(devices), owner, device("d-two"), 200);
        JsonNode firstPage = call(get(devices).param("size", "1"), owner, null, 200);
        assertTrue(firstPage.get("nextAfterId").isTextual());
        assertNotEquals(firstPage.at("/items/0/id"), call(get(devices).param("size","1").param("afterId", firstPage.get("nextAfterId").asText()), owner, null, 200).at("/items/0/id"));
        String guns = resource + "/guns";
        JsonNode g = call(post(guns), owner, gun("a1"), 200);
        call(post(guns), owner, gun("A1"), 409);
        call(post(guns), owner, gun("B").put("maxPowerKw",0), 400);
        call(post(guns), owner, gun("B").put("connectorType","BAD"), 400);
        assertEquals("UNKNOWN", g.path("gunStatus").asText());
        JsonNode updated = call(put(guns + "/" + g.get("id").asText()), owner, gun("a1").put("maxPowerKw",120), 200);
        assertEquals(g.get("qrToken"), updated.get("qrToken"));
        assertEquals(120, call(get("/api/v1/scan/guns/" + g.get("qrToken").asText()), null, null, 200).get("maxPowerKw").asInt());
    }

    @Test void scopesOperatorsAndStationManagersAndChecksNestedResources() throws Exception {
        String bob = login("demo_admin_b", "DemoB-Local-2026");
        call(get(devices), null, null, 401);
        call(post(devices), bob, device("foreign"), 404);
        ObjectNode manager = json.createObjectNode().put("username","equipment_chief").put("password","Chief-Local-88");
        call(post(station + "/managers"), owner, manager, 200);
        String chief = login("equipment_chief", "Chief-Local-88");
        String id = call(post(devices), chief, device("manager-pile"), 200).get("id").asText();
        String foreignStation = call(get("/api/v1/admin/stations"), bob, null, 200).at("/items/0/id").asText();
        String nested = "/api/v1/admin/stations/" + foreignStation + "/devices/" + id;
        call(get(nested), bob, null, 404);
        call(post(nested + "/guns"), bob, gun("X"), 404);
        String first = devices + "/" + id + "/guns";
        String gunId = call(post(first), chief, gun("01"), 200).get("id").asText();
        String other = call(post(devices), owner, device("manager-second"), 200).get("id").asText();
        call(put(devices + "/" + other + "/guns/" + gunId), owner, gun("01"), 404);
        call(delete(station + "/managers/equipment_chief"), owner, null, 200);
        call(get(first), chief, null, 404);
        call(put(devices + "/" + id), chief, device("manager-pile"), 404);
    }

    @Test void publicScanTracksStationPublicationAndTenantAvailability() throws Exception {
        String draft = "/api/v1/admin/stations/" + db.queryForObject("SELECT id FROM charge_station WHERE station_code='DRAFT'", Long.class);
        String id = call(post(draft + "/devices"), owner, device("private-pile"), 200).get("id").asText();
        String token = call(post(draft + "/devices/" + id + "/guns"), owner, gun("01"), 200).get("qrToken").asText();
        String scan = "/api/v1/scan/guns/" + token;
        call(get(scan), null, null, 404);
        call(put(draft + "/publication"), owner, json.createObjectNode().put("published", true), 200);
        JsonNode visible = call(get(scan), null, null, 200);
        assertEquals("PRIVATE-PILE", visible.get("deviceCode").asText());
        assertFalse(visible.has("tenantId"));
        db.update("UPDATE charge_station SET operating_status='CLOSED' WHERE station_code='DRAFT'");
        call(get(scan), null, null, 404);
        db.update("UPDATE charge_station SET operating_status='OPEN' WHERE station_code='DRAFT'");
        db.update("UPDATE operator_tenant SET enabled=FALSE WHERE tenant_code='DEMO_A'");
        try { call(get(scan), null, null, 404); } finally { db.update("UPDATE operator_tenant SET enabled=TRUE WHERE tenant_code='DEMO_A'"); }
    }
}
