package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.admin.DeviceHeartbeats;
import com.starcharge.server.admin.OperatorController;
import com.starcharge.server.admin.StationManagementService;
import com.starcharge.server.security.AdminTokens;
import com.starcharge.server.security.OwnerTokens;

import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${ORDERS_IT_DB_URL:jdbc:h2:mem:startorders;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${ORDERS_IT_DB_USER:sa}",
            "billing.worker.enabled=false",
            "spring.datasource.password=${ORDERS_IT_DB_PASSWORD:}"
        })
@AutoConfigureMockMvc
@Sql({"classpath:fixtures/demo.sql", "classpath:fixtures/demo_equipment.sql", "classpath:fixtures/demo_admin.sql"})
class ChargingOrdersTest {
    private static final String ORDERS = "/api/v1/owners/orders", CODE = "DEMO_A-PILE-01";
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired OwnerTokens tokens;
    @Autowired AdminTokens admins;
    @Autowired DeviceHeartbeats heartbeats;
    @Autowired StationManagementService stationManagers;
    @Autowired com.starcharge.server.admin.ChargingBills bills;
    byte[] key = new byte[32];
    String owner, other, gun;
    long site, reported;

    @BeforeEach
    void fixtures() throws Exception {
        for (String table :
                Arrays.asList(
                        "device_alarm_record",
                        "device_alarm",
                        "charge_owner_coupon",
                        "charge_coupon_campaign",
                        "charge_bill_evidence",
                        "charge_bill_meter_query",
                        "charge_order_detail",
                        "charge_bill",
                        "charge_order_energy_record",
                        "charge_stop_receipt",
                        "charge_stop_command",
                        "charge_start_receipt",
                        "charge_start_command",
                        "charge_order_price_period",
                        "charge_order",
                        "charge_price_rule",
                        "charge_owner")) db.update("DELETE FROM " + table);
        site =
                db.queryForObject(
                        "SELECT station_id FROM charge_device WHERE device_code=?",
                        Long.class,
                        CODE);
        db.update("DELETE FROM sys_operation_log WHERE station_id=? AND operation IN ('DEVICE_MAINTENANCE_ENABLE','DEVICE_MAINTENANCE_DISABLE')", site);
        db.update(
                "UPDATE charge_station SET published=TRUE,operating_status='OPEN' WHERE id=?",
                site);
        gun =
                db.queryForObject(
                        "SELECT qr_token FROM charge_gun g JOIN charge_device d ON d.id=g.device_id"
                                + " WHERE d.device_code=?",
                        String.class,
                        CODE);
        owner = account("13910000001");
        other = account("13910000002");
        db.update(
                "UPDATE charge_device SET heartbeat_key=?,last_report_ms=NULL,maintenance_enabled=FALSE WHERE device_code=?",
                key,
                CODE);
        heartbeat("IDLE", null);
        publish(1, 0.75);
    }

    private String account(String phone) {
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES(?,'fixture')", phone);
        return "Bearer "
                + tokens.issue(
                        db.queryForObject(
                                "SELECT id FROM charge_owner WHERE phone=?", Long.class, phone));
    }

    private void publish(int version, double rate) {
        db.update(
                "INSERT INTO charge_price_rule(station_id,name,version_no,effective_at)"
                        + " VALUES(?,'测试',?,?)",
                site,
                version,
                "2020-01-0" + version + " 00:00:00");
        long rule =
                db.queryForObject(
                        "SELECT id FROM charge_price_rule WHERE station_id=? AND version_no=?",
                        Long.class,
                        site,
                        version);
        db.update(
                "INSERT INTO charge_price_period"
                    + " VALUES(?,'DAILY','00:00','FLAT',?,0.2),(?,'2020-01-01','00:00','VALLEY',0.1,0)",
                rule,
                rate,
                rule);
    }

    private ObjectNode request() {
        return json.createObjectNode()
                .put("requestId", UUID.randomUUID().toString())
                .put("gunToken", gun)
                .put("versionNo", 1)
                .put("band", "FLAT")
                .put("electricityRate", 0.75)
                .put("serviceRate", 0.2);
    }

    private JsonNode submit(String token, ObjectNode body, int status) throws Exception {
        return data(
                http.perform(
                                post(ORDERS)
                                        .header("Authorization", token)
                                        .contentType("application/json")
                                        .content(body.toString()))
                        .andExpect(status().is(status)));
    }

    private JsonNode detail(String order) throws Exception {
        return data(
                http.perform(get(ORDERS + "/" + order).header("Authorization", owner))
                        .andExpect(status().isOk()));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsByteArray()).get("data");
    }

    private String sign(String text) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return Base64.getEncoder()
                .encodeToString(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
    }

    private JsonNode heartbeat(String gunState, ObjectNode receipt) throws Exception {
        return heartbeat(gunState, receipt, "startReceipt");
    }

    private JsonNode heartbeat(String gunState, ObjectNode receipt, String field) throws Exception {
        reported = Math.max(reported + 1, System.currentTimeMillis());
        ObjectNode report =
                json.createObjectNode().put("reportedAt", reported).put("online", gunState != null);
        ObjectNode guns = report.putObject("guns");
        if (gunState != null) guns.put("01", gunState);
        if (receipt != null) report.set(field, receipt);
        String body = report.toString();
        JsonNode response =
                data(
                        http.perform(
                                        post("/api/v1/device-events/" + CODE + "/heartbeat")
                                                .header(
                                                        "X-Device-Signature",
                                                        sign(CODE + "\n" + body))
                                                .contentType("application/json")
                                                .content(body))
                                .andExpect(status().isOk()));
        JsonNode command = response.path("command");
        if (command.isNull()) return command;
        String payload = command.path("payload").asText();
        JsonNode decoded = json.readTree(payload);
        String domain =
                "QUERY_READING".equals(decoded.path("action").asText())
                        ? "bill-reading"
                        : decoded.has("startCommandId") ? "stop-command" : "start-command";
        assertEquals(
                sign(domain + "\n" + CODE + "\n" + payload), command.get("signature").asText());
        return decoded;
    }

    private ObjectNode receipt(JsonNode command, String outcome) {
        ObjectNode r =
                json.createObjectNode()
                        .put("outcome", outcome)
                        .put("eventAt", System.currentTimeMillis());
        for (String field : Arrays.asList("gunNo", "orderNo", "sessionId", "commandId"))
            r.set(field, command.get(field));
        return r;
    }

    private String alarmsPath() {
        return "/api/v1/admin/stations/" + site + "/device-alarms";
    }

    private JsonNode alarm(String kind, JsonNode command, String verification) throws Exception {
        JsonNode items = data(http.perform(get(alarmsPath()).param("kind", kind)
                .header("Authorization", couponAdmin(admins))).andExpect(status().isOk())).path("items");
        assertEquals(1, items.size());
        JsonNode alarm = items.get(0);
        for (String field : Arrays.asList("gunNo", "orderNo", "sessionId", "commandId"))
            assertEquals(command.get(field), alarm.get(field));
        assertEquals(verification, alarm.get("verification").asText());
        assertEquals("PENDING".equals(verification), alarm.get("verifiedAt").isNull());
        assertTrue(alarm.get("recoveredAt").isNull());
        return alarm;
    }

    @Test
    void atomicReservationFreezesPriceAndScopesRetriesAndReads() throws Exception {
        ObjectNode body = request();
        String number = submit(owner, body, 200).get("orderNo").asText();
        publish(2, 1.35);
        assertEquals(number, submit(owner, body, 200).get("orderNo").asText());
        submit(owner, body.deepCopy().put("gunToken", UUID.randomUUID().toString()), 409);
        submit(other, request(), 409);
        http.perform(get(ORDERS + "/" + number).header("Authorization", other))
                .andExpect(status().isNotFound());
        http.perform(get(ORDERS).header("Authorization", other))
                .andExpect(jsonPath("$.data.items").isEmpty());
        http.perform(get(ORDERS)).andExpect(status().isUnauthorized());
        assertEquals(
                2,
                db.queryForObject(
                        "SELECT COUNT(*) FROM charge_order_price_period WHERE order_no=?",
                        Integer.class,
                        number));
        assertEquals(
                0.75,
                db.queryForObject(
                        "SELECT electricity_rate FROM charge_order_price_period WHERE order_no=?"
                                + " AND day_key='DAILY'",
                        Double.class,
                        number));
        assertEquals(
                1, db.queryForObject("SELECT COUNT(*) FROM charge_start_command", Integer.class));
    }

    @Test
    void checksFreshQuoteGunLeaseAndStationBeforeCreatingAnything() throws Exception {
        submit(owner, request().put("electricityRate", 0.5), 409);
        heartbeat("FAULT", null);
        submit(owner, request(), 409);
        heartbeat("IDLE", null);
        db.update(
                "UPDATE charge_device SET heartbeat_until=CURRENT_TIMESTAMP WHERE device_code=?",
                CODE);
        submit(owner, request(), 409);
        heartbeat("IDLE", null);
        db.update("UPDATE charge_station SET published=FALSE WHERE id=?", site);
        submit(owner, request(), 404);
        db.update("UPDATE charge_station SET published=TRUE WHERE id=?", site);
        db.update("DELETE FROM charge_price_rule");
        submit(owner, request(), 409);
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM charge_order", Integer.class));
    }

    @Test
    void conflictingStartEvidenceQueriesTheSessionAndRetainsTheOriginalReading() throws Exception {
        String number = submit(owner, request(), 200).get("orderNo").asText();
        JsonNode command = heartbeat("IDLE", null);
        ObjectNode started = receipt(command, "STARTED").put("meterKwh", 89);
        assertEquals("QUERY", heartbeat("IDLE", started).get("action").asText());
        assertEquals("VERIFYING", detail(number).get("state").asText());
        submit(other, request(), 409);
        heartbeat("CHARGING", started);
        heartbeat("CHARGING", started.deepCopy().put("meterKwh", 900));
        assertEquals("VERIFYING", detail(number).get("state").asText());
        assertEquals(89, detail(number).get("startMeterKwh").asInt());
        heartbeat("CHARGING", started);
        assertEquals("CHARGING", detail(number).get("state").asText());
    }

    @Test
    void lostReceiptRetainsGunUntilMatchedSessionEvidenceAndNeverTouchesNextOrder()
            throws Exception {
        String number = submit(owner, request(), 200).get("orderNo").asText();
        JsonNode command = heartbeat("IDLE", null);
        assertEquals("START", command.get("action").asText());
        assertEquals(command, heartbeat("IDLE", null));
        assertEquals(
                "QUERY", heartbeat("IDLE", receipt(command, "RECEIVED")).get("action").asText());
        assertTrue(detail(number).get("acknowledged").asBoolean());
        assertEquals("PENDING_START", detail(number).get("state").asText());
        db.update("UPDATE charge_start_command SET expires_ms=0");
        heartbeats.expire();
        assertEquals("VERIFYING", detail(number).get("state").asText());
        alarm("START_TIMEOUT", command, "PENDING");
        ObjectNode started = receipt(command, "STARTED").put("meterKwh", 12.345);
        heartbeat("IDLE", started);
        heartbeat("CHARGING", started.deepCopy().put("sessionId", UUID.randomUUID().toString()));
        heartbeat("IDLE", receipt(command, "UNKNOWN"));
        submit(other, request(), 409);
        assertEquals("VERIFYING", detail(number).get("state").asText());
        heartbeat("CHARGING", started);
        assertEquals(12.345, detail(number).get("startMeterKwh").asDouble());
        alarm("START_TIMEOUT", command, "STARTED");
        heartbeat(null, null);
        assertEquals("VERIFYING", detail(number).get("state").asText());
        heartbeat("CHARGING", started);
        assertEquals("CHARGING", detail(number).get("state").asText());
        heartbeat("CHARGING", receipt(command, "REJECTED"));
        assertEquals("CHARGING", detail(number).get("state").asText());
        ObjectNode ended = receipt(command, "ENDED").put("meterKwh", 15);
        heartbeat("IDLE", ended);
        assertEquals("AWAITING_REVIEW", detail(number).get("state").asText());
        String next = submit(owner, request(), 200).get("orderNo").asText();
        heartbeat("IDLE", ended);
        heartbeat("IDLE", receipt(command, "REJECTED"));
        assertEquals("PENDING_START", detail(next).get("state").asText());
        submit(other, request(), 409);
        JsonNode newCommand = heartbeat("IDLE", null);
        heartbeat("IDLE", receipt(newCommand, "REJECTED").put("reason", "设备已拒绝"));
        assertEquals("CANCELLED", detail(next).get("state").asText());
        alarm("START_REJECTED", newCommand, "CONFIRMED");
        submit(other, request(), 200);
    }

    @Test
    void offlineStartTimeoutStaysUnverifiedAfterClosureUntilAcceptedRejection() throws Exception {
        String order = submit(owner, request(), 200).path("orderNo").asText();
        JsonNode start = heartbeat("IDLE", null);
        heartbeat(null, null);
        assertEquals("VERIFYING", detail(order).path("state").asText());
        db.update("UPDATE charge_start_command SET expires_ms=0 WHERE order_no=?", order);
        heartbeats.expire();
        JsonNode timeout = alarm("START_TIMEOUT", start, "PENDING");
        String path = alarmsPath() + "/" + timeout.path("id").asText();
        String outsider = "Bearer " + admins.issue(db.queryForObject(
                "SELECT id FROM sys_admin WHERE username='demo_admin_b'", Long.class));
        http.perform(get(alarmsPath()).param("kind", "START_TIMEOUT").header("Authorization", outsider))
                .andExpect(status().isNotFound());
        http.perform(get(path).header("Authorization", outsider)).andExpect(status().isNotFound());
        http.perform(post(path + "/actions").header("Authorization", outsider).contentType("application/json")
                .content("{\"action\":\"CLOSE\",\"note\":\"越权\"}")).andExpect(status().isNotFound());
        http.perform(post(path + "/actions").header("Authorization", couponAdmin(admins))
                        .contentType("application/json").content("{\"action\":\"CLOSE\",\"note\":\"继续留意\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.alarm.verification").value("PENDING"));
        heartbeats.expire();
        heartbeat("CHARGING", receipt(start, "REJECTED"));
        heartbeat("IDLE", receipt(start, "REJECTED").put("eventAt", 1));
        heartbeat("IDLE", receipt(start, "REJECTED").put("commandId", UUID.randomUUID().toString()));
        assertEquals("CLOSED", alarm("START_TIMEOUT", start, "PENDING").path("state").asText());
        assertEquals("VERIFYING", detail(order).path("state").asText());
        submit(other, request(), 409);
        ObjectNode rejected = receipt(start, "REJECTED");
        heartbeat("IDLE", rejected);
        heartbeat("IDLE", rejected);
        assertEquals("CANCELLED", detail(order).path("state").asText());
        assertEquals("CLOSED", alarm("START_TIMEOUT", start, "REJECTED").path("state").asText());
        alarm("START_REJECTED", start, "CONFIRMED");

        submit(other, request(), 200);
        JsonNode next = heartbeat("IDLE", null);
        db.update("UPDATE charge_start_command SET expires_ms=0 WHERE order_no=?", next.path("orderNo").asText());
        heartbeat("IDLE", rejected);
        assertEquals("PENDING", db.queryForObject("SELECT verification FROM device_alarm"
                + " WHERE order_no=? AND kind='START_TIMEOUT'", String.class, next.path("orderNo").asText()));
    }

    private JsonNode runningOrder() throws Exception {
        submit(owner, request(), 200);
        JsonNode cmd = heartbeat("IDLE", null);
        heartbeat("CHARGING", receipt(cmd, "STARTED").put("meterKwh", 100));
        return cmd;
    }

    @Test
    void maintenanceBlocksNewOrdersWithoutInterruptingExistingCommandsAndMetering() throws Exception {
        ObjectNode original = request();
        String order = submit(owner, original, 200).path("orderNo").asText();
        String path = maintenancePath();
        String admin = couponAdmin(admins);
        setMaintenance(path, admin, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maintenanceEnabled").value(true))
                .andExpect(jsonPath("$.data.connectionStatus").value("ONLINE"));
        setMaintenance(path, admin, true).andExpect(status().isOk());
        assertEquals(1, countMaintenanceAudit("DEVICE_MAINTENANCE_ENABLE"));
        assertEquals(order, submit(owner, original, 200).path("orderNo").asText());
        assertMaintenanceBlocked(other, request());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM charge_start_command", Integer.class));
        http.perform(get("/api/v1/scan/guns/" + gun)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maintenanceEnabled").value(true));

        JsonNode start = heartbeat("IDLE", null);
        assertEquals("START", start.path("action").asText());
        ObjectNode started = receipt(start, "STARTED").put("meterKwh", 100);
        heartbeat("CHARGING", started);
        assertEquals("CHARGING", detail(order).path("state").asText());
        assertEquals("ACCEPTED", sendSample(sample(start, started.path("eventAt").asLong() + 1, 100.1)));
        assertEquals("STOPPING", stop(order, owner, 200).path("state").asText());
        JsonNode stopCommand = heartbeat("CHARGING", null);
        assertEquals("STOP", stopCommand.path("action").asText());
        heartbeat("IDLE", receipt(stopCommand, "ENDED").put("meterKwh", 101), "stopReceipt");
        assertEquals("AWAITING_REVIEW", detail(order).path("state").asText());
        assertMaintenanceBlocked(other, request());
        setMaintenance(path, admin, false).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.maintenanceEnabled").value(false));
        assertEquals(1, countMaintenanceAudit("DEVICE_MAINTENANCE_DISABLE"));
        assertNotEquals(order, submit(other, request(), 200).path("orderNo").asText());
    }

    @Test
    void maintenanceRequiresStationGrantMatchingDeviceAndExplicitState() throws Exception {
        String path = maintenancePath();
        String admin = couponAdmin(admins);
        String outsider = "Bearer " + admins.issue(db.queryForObject(
                "SELECT id FROM sys_admin WHERE username='demo_admin_b'", Long.class));
        long foreignDevice = db.queryForObject("SELECT id FROM charge_device WHERE device_code='DEMO_B-PILE-01'", Long.class);
        http.perform(put(path).contentType("application/json").content("{\"enabled\":true}")).andExpect(status().isUnauthorized());
        setMaintenance(path, outsider, true).andExpect(status().isNotFound());
        setMaintenance("/api/v1/admin/stations/" + site + "/devices/" + foreignDevice + "/maintenance", admin, true)
                .andExpect(status().isNotFound());
        http.perform(put(path).header("Authorization", admin).contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest());
        assertFalse(db.queryForObject("SELECT maintenance_enabled FROM charge_device WHERE device_code=?", Boolean.class, CODE));

        long adminId = db.queryForObject("SELECT id FROM sys_admin WHERE username='demo_admin_a'", Long.class);
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "maintenance_test_manager";
        credentials.password = "Maintenance-Test-2026";
        stationManagers.createManager(adminId, site, credentials);
        long managerId = db.queryForObject("SELECT id FROM sys_admin WHERE username=?", Long.class, credentials.username);
        setMaintenance(path, "Bearer " + admins.issue(managerId), true).andExpect(status().isOk());
        assertEquals(managerId, db.queryForObject("SELECT admin_id FROM sys_operation_log WHERE station_id=? AND operation=? AND reason=?",
                Long.class, site, "DEVICE_MAINTENANCE_ENABLE", CODE));
    }

    @Test
    void maintenanceAndNewOrderSerializeOnTheSameStationAndDevice() throws Exception {
        final String path = maintenancePath(), admin = couponAdmin(admins);
        final ObjectNode body = request();
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> toggle = pool.submit(() -> {
                assertTrue(go.await(5, TimeUnit.SECONDS));
                setMaintenance(path, admin, true).andExpect(status().isOk());
                return null;
            });
            Future<MvcResult> start = pool.submit(() -> {
                assertTrue(go.await(5, TimeUnit.SECONDS));
                return http.perform(post(ORDERS).header("Authorization", owner).contentType("application/json").content(body.toString())).andReturn();
            });
            go.countDown();
            toggle.get(10, TimeUnit.SECONDS);
            MvcResult result = start.get(10, TimeUnit.SECONDS);
            int code = result.getResponse().getStatus();
            assertTrue(code == 200 || code == 409);
            if (code == 409) {
                assertEquals("DEVICE_MAINTENANCE", json.readTree(result.getResponse().getContentAsByteArray()).path("code").asText());
            }
            assertMaintenanceBlocked(other, request());
            assertEquals(code == 200 ? 1 : 0, db.queryForObject("SELECT COUNT(*) FROM charge_order", Integer.class));
        } finally {
            pool.shutdownNow();
        }
    }

    private String maintenancePath() {
        long device = db.queryForObject("SELECT id FROM charge_device WHERE device_code=?", Long.class, CODE);
        return "/api/v1/admin/stations/" + site + "/devices/" + device + "/maintenance";
    }

    private ResultActions setMaintenance(String path, String admin, boolean enabled) throws Exception {
        return http.perform(put(path).header("Authorization", admin).contentType("application/json")
                .content(json.createObjectNode().put("enabled", enabled).toString()));
    }

    private int countMaintenanceAudit(String operation) {
        return db.queryForObject("SELECT COUNT(*) FROM sys_operation_log WHERE station_id=? AND operation=? AND reason=?",
                Integer.class, site, operation, CODE);
    }

    private void assertMaintenanceBlocked(String bearer, ObjectNode body) throws Exception {
        http.perform(post(ORDERS).header("Authorization", bearer).contentType("application/json").content(body.toString()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("DEVICE_MAINTENANCE"));
    }

    private JsonNode stop(String number, String token, int expected) throws Exception {
        return data(
                http.perform(post(ORDERS + "/" + number + "/stop").header("Authorization", token))
                        .andExpect(status().is(expected)));
    }

    @Test
    void stopIsOwnedIdempotentAndWaitsForEvidenceBeforeReleasingGun() throws Exception {
        String number = submit(owner, request(), 200).get("orderNo").asText();
        stop(number, owner, 409);
        JsonNode start = heartbeat("IDLE", null);
        ObjectNode started = receipt(start, "STARTED").put("meterKwh", 100);
        heartbeat("CHARGING", started);
        http.perform(post(ORDERS + "/" + number + "/stop")).andExpect(status().isUnauthorized());
        stop(number, other, 404);
        JsonNode first = stop(number, owner, 200);
        assertEquals("STOPPING", first.get("state").asText());
        assertEquals(first, stop(number, owner, 200));
        JsonNode cmd = heartbeat("CHARGING", started);
        assertEquals("STOP", cmd.get("action").asText());
        assertEquals(start.get("commandId"), cmd.get("startCommandId"));
        assertNotEquals(start.get("commandId"), cmd.get("commandId"));
        assertEquals(cmd, heartbeat("CHARGING", null));
        ObjectNode ack = receipt(cmd, "RECEIVED");
        assertEquals(
                "QUERY_STOP", heartbeat("CHARGING", ack, "stopReceipt").get("action").asText());
        assertTrue(detail(number).get("stopAcknowledged").asBoolean());
        assertEquals(
                "ACCEPTED", sendSample(sample(start, started.get("eventAt").asLong() + 1, 100.1)));
        assertTrue(meterView(start).get("fresh").asBoolean());
        ObjectNode ended = receipt(cmd, "ENDED").put("meterKwh", 101.125).put("reason", "车主主动停止充电");
        heartbeat(
                "IDLE",
                ended.deepCopy().put("sessionId", UUID.randomUUID().toString()),
                "stopReceipt");
        assertEquals("VERIFYING", detail(number).get("state").asText());
        submit(other, request(), 409);
        heartbeat("CHARGING", ended, "stopReceipt");
        assertEquals("VERIFYING", detail(number).get("state").asText());
        heartbeat("IDLE", ended, "stopReceipt");
        JsonNode done = detail(number);
        assertEquals("AWAITING_REVIEW", done.get("state").asText());
        assertEquals(ended.get("eventAt"), done.get("endedAt"));
        assertEquals(101.125, done.get("endMeterKwh").asDouble());
        assertEquals(done, stop(number, owner, 200));
        String next = submit(owner, request(), 200).get("orderNo").asText();
        heartbeat("IDLE", ended, "stopReceipt");
        heartbeat("IDLE", ended.deepCopy().put("meterKwh", 123), "stopReceipt");
        assertEquals(done, detail(number));
        assertEquals("PENDING_START", detail(next).get("state").asText());
        assertEquals(
                3, db.queryForObject("SELECT COUNT(*) FROM charge_stop_receipt", Integer.class));
    }

    @Test
    void offlineStopSurvivesExpiryAndFaultMayCompleteItWithoutAnEndReading() throws Exception {
        JsonNode start = runningOrder();
        String number = start.get("orderNo").asText();
        heartbeat(null, null);
        assertEquals("VERIFYING", stop(number, owner, 200).get("state").asText());
        db.update("UPDATE charge_stop_command SET expires_ms=0");
        heartbeats.expire();
        JsonNode query = heartbeat("IDLE", null);
        assertEquals("QUERY_STOP", query.get("action").asText());
        JsonNode pending = alarm("STOP_TIMEOUT", query, "PENDING");
        ObjectNode live =
                receipt(query, "STARTED")
                        .put("eventAt", detail(number).get("startedAt").asLong())
                        .put("meterKwh", 100);
        JsonNode stop = heartbeat("CHARGING", live, "stopReceipt");
        assertEquals("STOP", stop.get("action").asText());
        db.update("UPDATE charge_stop_command SET expires_ms=0");
        heartbeats.expire();
        assertEquals(
                "STOPPING",
                db.queryForObject(
                        "SELECT prior_state FROM charge_order WHERE order_no=?",
                        String.class,
                        number));
        assertEquals("QUERY_STOP", heartbeat("IDLE", null).get("action").asText());
        JsonNode resumed = heartbeat("CHARGING", live, "stopReceipt");
        assertEquals(stop.get("commandId"), resumed.get("commandId"));
        assertEquals("STOP", resumed.get("action").asText());
        assertTrue(resumed.get("expiresAt").asLong() > System.currentTimeMillis());
        assertEquals(pending, alarm("STOP_TIMEOUT", query, "PENDING"));
        heartbeat("FAULT", null);
        alarm("STOP_TIMEOUT", query, "PENDING");
        assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM device_alarm WHERE kind='CHARGE_FAULT'", Integer.class));
        submit(other, request(), 409);
        ObjectNode fault = receipt(start, "ENDED").put("reason", "设备故障");
        heartbeat("FAULT", fault);
        heartbeat("FAULT", fault);
        alarm("STOP_TIMEOUT", query, "ENDED");
        assertEquals("CRITICAL", alarm("CHARGE_FAULT", start, "CONFIRMED").path("severity").asText());
        JsonNode ended = stop(number, owner, 200);
        assertEquals("AWAITING_REVIEW", ended.get("state").asText());
        assertTrue(ended.get("endMeterKwh").isNull());
        assertEquals("设备故障", ended.get("reason").asText());
        assertEquals(
                ended.get("endedAt").asLong(),
                db.queryForObject("SELECT completed_ms FROM charge_stop_command", Long.class)
                        .longValue());
    }

    private ObjectNode sample(JsonNode cmd, long at, double meter) {
        return json.createObjectNode()
                .put("orderNo", cmd.get("orderNo").asText())
                .put("sessionId", cmd.get("sessionId").asText())
                .put("gunNo", "01")
                .put("sampledAt", at)
                .put("meterKwh", meter)
                .put("powerKw", 3.6)
                .put("voltageV", 240)
                .put("currentA", 15);
    }

    private ResultActions meterReport(ObjectNode s, String signature) throws Exception {
        return http.perform(
                post("/api/v1/device-events/" + CODE + "/meter")
                        .header("X-Device-Signature", signature)
                        .contentType("application/json")
                        .content(s.toString()));
    }

    private String sendSample(ObjectNode s) throws Exception {
        return data(meterReport(s, sign("meter\n" + CODE + "\n" + s)).andExpect(status().isOk()))
                .get("disposition")
                .asText();
    }

    private JsonNode meterView(JsonNode cmd) throws Exception {
        return data(
                http.perform(
                                get(ORDERS + "/" + cmd.get("orderNo").asText() + "/meter")
                                        .header("Authorization", owner))
                        .andExpect(status().isOk()));
    }

    @Test
    void samplesRequireTheActualSessionAndNeverExtendTheLeaseOrChangeTheOrder() throws Exception {
        JsonNode cmd = runningOrder();
        String order = cmd.get("orderNo").asText(), path = ORDERS + "/" + order + "/meter";
        long start = detail(order).get("startedAt").asLong();
        ObjectNode s = sample(cmd, start + 200, 101.25);
        assertTrue(meterView(cmd).get("sampledAt").isNull());
        http.perform(get(path)).andExpect(status().isUnauthorized());
        http.perform(get(path).header("Authorization", other)).andExpect(status().isNotFound());
        meterReport(s, sign(CODE + "\n" + s)).andExpect(status().isUnauthorized());
        assertEquals(
                "INACTIVE_SESSION",
                sendSample(s.deepCopy().put("sessionId", UUID.randomUUID().toString())));
        assertEquals("INACTIVE_SESSION", sendSample(s.deepCopy().put("gunNo", "02")));
        assertEquals("INVALID_TIME", sendSample(sample(cmd, start - 1, 100)));
        assertEquals(
                "INVALID_TIME", sendSample(sample(cmd, System.currentTimeMillis() + 60000, 100)));
        assertEquals("ACCEPTED", sendSample(s));
        assertEquals("DUPLICATE", sendSample(s));
        assertEquals("CONFLICT", sendSample(s.deepCopy().put("powerKw", 9)));
        assertEquals("OUT_OF_ORDER", sendSample(sample(cmd, start + 100, 100.25)));
        assertEquals(1.25, meterView(cmd).get("energyKwh").asDouble());
        assertEquals("METER_ROLLBACK", sendSample(sample(cmd, start + 300, 99)));
        JsonNode view = meterView(cmd);
        assertEquals(101.25, view.get("meterKwh").asDouble());
        assertFalse(view.get("fresh").asBoolean());
        assertEquals("METER_ROLLBACK", view.get("priceIssue").asText());
        assertTrue(view.get("estimatedAmount").isNull());
        assertEquals("ACCEPTED", sendSample(sample(cmd, start + 400, 102)));
        assertTrue(meterView(cmd).get("estimatedAmount").isNull());
        assertEquals(
                3,
                db.queryForObject(
                        "SELECT COUNT(*) FROM charge_order_energy_record", Integer.class));
        db.update(
                "UPDATE charge_device SET heartbeat_until=CURRENT_TIMESTAMP WHERE device_code=?",
                CODE);
        assertEquals("INACTIVE_SESSION", sendSample(sample(cmd, start + 500, 110)));
        assertFalse(meterView(cmd).get("online").asBoolean());
        heartbeat("IDLE", receipt(cmd, "ENDED").put("meterKwh", 102));
        submit(other, request(), 200);
        assertEquals("INACTIVE_SESSION", sendSample(sample(cmd, start + 600, 115)));
        assertEquals("AWAITING_REVIEW", detail(order).get("state").asText());
    }

    private long midnight(String date) {
        return java.time.LocalDate.parse(date)
                .atStartOfDay(java.time.ZoneId.of("Asia/Shanghai"))
                .toInstant()
                .toEpochMilli();
    }

    @Test
    void peakValleyAndHolidayDeltasUseFrozenRatesWithSeparateRounding() throws Exception {
        JsonNode cmd = runningOrder();
        String order = cmd.get("orderNo").asText();
        long boundary = midnight("2025-11-30") - 2 * 3600000;
        db.update(
                "UPDATE charge_order SET started_ms=? WHERE order_no=?", boundary - 600000, order);
        db.update(
                "UPDATE charge_order_price_period SET electricity_rate=1,service_rate=0.3 WHERE"
                        + " order_no=? AND day_key='DAILY'",
                order);
        db.update(
                "INSERT INTO charge_order_price_period"
                    + " VALUES(?,'DAILY','22:00','VALLEY',0.5,0.3),(?,'2025-11-30','00:00','FLAT',0,0)",
                order,
                order);
        publish(2, 1.99);
        assertEquals("ACCEPTED", sendSample(sample(cmd, boundary, 102.505)));
        assertEquals("ACCEPTED", sendSample(sample(cmd, boundary + 1200000, 106.515)));
        JsonNode view = meterView(cmd);
        assertEquals(4.51, view.get("electricityFee").asDouble());
        assertEquals(1.95, view.get("serviceFee").asDouble());
        assertEquals(6.46, view.get("estimatedAmount").asDouble());
        assertFalse(view.get("fresh").asBoolean());
        long holiday = midnight("2025-11-30");
        sendSample(sample(cmd, holiday, 106.515));
        sendSample(sample(cmd, holiday + 60000, 107.515));
        assertEquals(6.46, meterView(cmd).get("estimatedAmount").asDouble());
    }

    @Test
    void missingBoundaryKeepsUsageAndWithholdsTheAmount() throws Exception {
        JsonNode cmd = runningOrder();
        String order = cmd.get("orderNo").asText();
        long boundary = midnight("2025-12-25");
        db.update("UPDATE charge_order SET started_ms=? WHERE order_no=?", boundary - 30000, order);
        db.update(
                "INSERT INTO charge_order_price_period VALUES(?,'2025-12-25','00:00','VALLEY',0,0)",
                order);
        sendSample(sample(cmd, boundary + 30000, 103));
        JsonNode view = meterView(cmd);
        assertEquals(3, view.get("energyKwh").asInt());
        assertEquals("MISSING_BOUNDARY", view.get("priceIssue").asText());
        assertTrue(view.get("estimatedAmount").isNull());
    }

    @Test
    void missingBoundaryQueriesOriginalDeviceAndBooksEachFeeOnlyOnce() throws Exception {
        JsonNode start = runningOrder();
        String order = start.get("orderNo").asText();
        long at = midnight("2025-11-30") - 7200000;
        db.update(
                "UPDATE charge_order SET created_ms=?,started_ms=? WHERE order_no=?",
                at - 700000,
                at - 600000,
                order);
        db.update(
                "UPDATE charge_order_price_period SET"
                        + " band='PEAK',electricity_rate=1,service_rate=.3 WHERE order_no=?",
                order);
        db.update(
                "INSERT INTO charge_order_price_period VALUES(?,'DAILY','22:00','VALLEY',.5,.3)",
                order);
        heartbeat(
                "IDLE",
                receipt(start, "ENDED").put("eventAt", at + 1200000).put("meterKwh", 106.515));
        bills.settle(order);
        String path = ORDERS + "/" + order + "/bill";
        assertEquals("AWAITING_REVIEW", detail(order).get("state").asText());
        http.perform(get(path).header("Authorization", other)).andExpect(status().isNotFound());
        JsonNode query = heartbeat("IDLE", null);
        assertEquals("QUERY_READING", query.get("action").asText());
        assertEquals(at, query.get("readingAt").asLong());
        ObjectNode proof = json.createObjectNode();
        for (String field :
                Arrays.asList("gunNo", "orderNo", "commandId", "sessionId", "readingAt"))
            proof.set(field, query.get(field));
        proof.put("meterKwh", 102.505);
        heartbeat(
                "IDLE",
                proof.deepCopy().put("sessionId", UUID.randomUUID().toString()),
                "billReading");
        bills.settle(order);
        assertEquals("AWAITING_REVIEW", detail(order).get("state").asText());
        heartbeat("IDLE", proof, "billReading");
        bills.settle(order);
        bills.settle(order);
        JsonNode bill =
                data(http.perform(get(path).header("Authorization", owner))
                                .andExpect(status().isOk()))
                        .get("bill");
        assertEquals(2, bill.get("lines").size());
        assertEquals(4.51, bill.get("electricityFee").asDouble());
        assertEquals(1.95, bill.get("serviceFee").asDouble());
        assertEquals(6.515, bill.get("energyKwh").asDouble());
        assertEquals(6.46, bill.get("payable").asDouble());
        assertEquals("PENDING_PAYMENT", detail(order).get("state").asText());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM charge_bill", Integer.class));
    }

    @Test
    void zeroUseCompletesAndRollbackRetainsUnbilledOrder() throws Exception {
        JsonNode cmd = runningOrder();
        String order = cmd.get("orderNo").asText();
        heartbeat("IDLE", receipt(cmd, "ENDED").put("meterKwh", 100));
        bills.settle(order);
        assertEquals("COMPLETED", detail(order).get("state").asText());
        JsonNode next = runningOrder();
        String n = next.get("orderNo").asText();
        heartbeat("IDLE", receipt(next, "ENDED").put("meterKwh", 90));
        bills.settle(n);
        assertEquals("AWAITING_REVIEW", detail(n).get("state").asText());
        assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM charge_bill", Integer.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @Sql({
        "classpath:fixtures/demo.sql",
        "classpath:fixtures/demo_equipment.sql",
        "classpath:fixtures/demo_admin.sql"
    })
    void selfClaimedCouponSettlesOnceAndRemainsTraceableAfterClosure(boolean levelBenefit, @Autowired AdminTokens admins)
            throws Exception {
        String admin =
                "Bearer "
                        + admins.issue(
                                db.queryForObject(
                                        "SELECT id FROM sys_admin WHERE username='demo_admin_a'",
                                        Long.class));
        String base = "/api/v1/admin/stations/" + site + "/coupon-campaigns";
        ObjectNode terms =
                json.createObjectNode()
                        .put("requestId", UUID.randomUUID().toString())
                        .put("name", "车主自领券")
                        .put("amount", "1.00")
                        .put("minimumAmount", "1.50")
                        .put("quantity", 1)
                        .put("claimDays", 7)
                        .put("validDays", 1)
                        .put("reserveForLevels", levelBenefit);
        String campaign =
                data(http.perform(
                                        post(base)
                                                .header("Authorization", admin)
                                                .contentType("application/json")
                                                .content(terms.toString()))
                                .andExpect(status().isOk()))
                        .get("id")
                        .asText();
        if (levelBenefit) {
            Long tenant = db.queryForObject("SELECT tenant_id FROM charge_station WHERE id=?", Long.class, site);
            ObjectNode guide = json.createObjectNode().put("requestId", UUID.randomUUID().toString()).put("expectedRevision", 0);
            guide.putArray("levels").add(json.createObjectNode().put("name", "普通").put("minGrowth", 0).put("description", "普通车主"));
            http.perform(put("/api/v1/admin/operators/" + tenant + "/membership-levels").header("Authorization", admin)
                            .contentType("application/json").content(guide.toString())).andExpect(status().isOk());
            http.perform(put(base + "/" + campaign + "/level-benefit").header("Authorization", admin)
                            .contentType("application/json").content("{\"expectedRevision\":1,\"guideRevision\":1,\"minRank\":1}"))
                    .andExpect(status().isOk());
        }
        String claimPath = "/api/v1/owners/coupon-campaigns/" + campaign + "/claim";
        String coupon =
                data(http.perform(post(claimPath).header("Authorization", owner))
                                .andExpect(status().isOk()))
                        .get("couponNo")
                        .asText();
        if (levelBenefit) {
            http.perform(put(base + "/" + campaign + "/level-benefit").header("Authorization", admin)
                            .contentType("application/json").content("{\"expectedRevision\":2,\"guideRevision\":1,\"minRank\":0}"))
                    .andExpect(status().isOk());
        } else {
            http.perform(post(base + "/" + campaign + "/close").header("Authorization", admin)).andExpect(status().isOk());
        }
        String usedOrder = null;
        for (int session = 0; session < 3; session++) {
            JsonNode command = runningOrder();
            String order = command.get("orderNo").asText();
            heartbeat("IDLE", receipt(command, "ENDED").put("meterKwh", session == 0 ? 101 : 102));
            bills.settle(order);
            bills.settle(order);
            JsonNode bill =
                    data(http.perform(
                                            get(ORDERS + "/" + order + "/bill")
                                                    .header("Authorization", owner))
                                    .andExpect(status().isOk()))
                            .get("bill");
            assertEquals(session == 1 ? 1.00 : 0.00, bill.get("discountAmount").asDouble());
            if (session == 1) {
                assertEquals(0.90, bill.get("payable").asDouble());
                usedOrder = order;
            }
        }
        JsonNode held =
                data(
                        http.perform(post(claimPath).header("Authorization", owner))
                                .andExpect(status().isOk()));
        assertEquals(coupon, held.get("couponNo").asText());
        assertEquals(usedOrder, held.get("usedOrder").asText());
        assertEquals("USED", held.get("state").asText());
    }

    @Test
    @Sql({
        "classpath:fixtures/demo.sql",
        "classpath:fixtures/demo_equipment.sql",
        "classpath:fixtures/demo_admin.sql"
    })
    void eligibleCouponIsConsumedOnceAndTheDiscountCannotExceedTheTotal() throws Exception {
        JsonNode cmd = runningOrder();
        String order = cmd.get("orderNo").asText();
        long end = System.currentTimeMillis();
        heartbeat("IDLE", receipt(cmd, "ENDED").put("eventAt", end).put("meterKwh", 101));
        String insert =
                "INSERT INTO"
                    + " charge_owner_coupon(coupon_no,station_id,owner_id,source_order,issued_by,request_id,name,amount,minimum_amount,issued_ms,expires_ms)"
                    + " SELECT ?,station_id,owner_id,order_no,(SELECT id FROM sys_admin WHERE"
                    + " username='demo_admin_a'),?,'测试券',?,?,?,? FROM charge_order WHERE"
                    + " order_no=?";
        for (long[] values :
                new long[][] {
                    {20, 0, end - 4000, end},
                    {50, 10, end - 2000, end + 600000},
                    {1, 0, end - 2000, end + 600000},
                    {3, 0, end + 1, end + 600000}
                })
            db.update(
                    insert,
                    UUID.randomUUID().toString(),
                    UUID.randomUUID().toString(),
                    values[0],
                    values[1],
                    values[2],
                    values[3],
                    order);
        bills.settle(order);
        bills.settle(order);
        JsonNode value =
                data(http.perform(
                                        get(ORDERS + "/" + order + "/bill")
                                                .header("Authorization", owner))
                                .andExpect(status().isOk()))
                        .get("bill");
        assertEquals(.95, value.get("discountAmount").asDouble());
        assertEquals(0, value.get("payable").asInt());
        assertEquals("COMPLETED", detail(order).get("state").asText());
        assertEquals(
                1,
                db.queryForObject(
                        "SELECT COUNT(*) FROM charge_owner_coupon WHERE used_order IS NOT NULL",
                        Integer.class));
    }

    private String endedCouponOrder(double meter) throws Exception {
        JsonNode command = runningOrder();
        long end = Math.max(System.currentTimeMillis(), reported + 1);
        heartbeat("IDLE", receipt(command, "ENDED").put("eventAt", end).put("meterKwh", meter));
        return command.get("orderNo").asText();
    }

    private ObjectNode couponTerms(String name) {
        return json.createObjectNode()
                .put("requestId", UUID.randomUUID().toString())
                .put("name", name)
                .put("minimumAmount", "0.00")
                .put("validDays", 7);
    }

    private ResultActions issueCoupon(String admin, String source, ObjectNode terms)
            throws Exception {
        return http.perform(
                post("/api/v1/admin/stations/" + site + "/billing/" + source + "/coupons")
                        .header("Authorization", admin)
                        .contentType("application/json")
                        .content(terms.toString()));
    }

    private String couponAdmin(AdminTokens admins) {
        return "Bearer "
                + admins.issue(
                        db.queryForObject(
                                "SELECT id FROM sys_admin WHERE username='demo_admin_a'",
                                Long.class));
    }

    private JsonNode couponBill(String order) throws Exception {
        return data(http.perform(get(ORDERS + "/" + order + "/bill").header("Authorization", owner))
                        .andExpect(status().isOk()))
                .get("bill");
    }

    @Test
    @Sql({
        "classpath:fixtures/demo.sql",
        "classpath:fixtures/demo_equipment.sql",
        "classpath:fixtures/demo_admin.sql"
    })
    void manualCouponsCompareActualSavingsAndKeepTheLosingCoupon(@Autowired AdminTokens admins)
            throws Exception {
        String source = endedCouponOrder(101);
        String admin = couponAdmin(admins);
        ObjectNode fixed = couponTerms("满二十减三").put("minimumAmount", 20).put("amount", 3);
        assertEquals(
                "FIXED",
                data(issueCoupon(admin, source, fixed).andExpect(status().isOk()))
                        .get("couponType")
                        .asText());
        ObjectNode percent =
                couponTerms("八折")
                        .put("minimumAmount", 20)
                        .put("couponType", "DISCOUNT")
                        .put("payPercent", 80);
        JsonNode issued = data(issueCoupon(admin, source, percent).andExpect(status().isOk()));
        assertEquals(80, issued.get("payPercent").asInt());
        assertTrue(issued.get("amount").isNull());
        assertEquals(issued, data(issueCoupon(admin, source, percent).andExpect(status().isOk())));
        issueCoupon(admin, source, percent.deepCopy().put("payPercent", 79))
                .andExpect(status().isConflict());
        issueCoupon(
                        admin,
                        source,
                        fixed.deepCopy().put("requestId", percent.get("requestId").asText()))
                .andExpect(status().isConflict());
        issueCoupon(admin, source, percent.deepCopy().put("payPercent", 80.5))
                .andExpect(status().isBadRequest());
        String first = endedCouponOrder(121.053);
        bills.settle(first);
        JsonNode discounted = couponBill(first);
        assertEquals("八折", discounted.get("couponName").asText());
        assertEquals(4.00, discounted.get("discountAmount").asDouble());
        assertEquals(16.00, discounted.get("payable").asDouble());
        issueCoupon(
                        admin,
                        source,
                        couponTerms("九折").put("couponType", "DISCOUNT").put("payPercent", 90))
                .andExpect(status().isOk());
        String second = endedCouponOrder(121.053);
        bills.settle(second);
        JsonNode fixedBill = couponBill(second);
        assertEquals("满二十减三", fixedBill.get("couponName").asText());
        assertEquals(17.00, fixedBill.get("payable").asDouble());
        bills.settle(first);
        assertEquals(discounted, couponBill(first));
        assertEquals(
                first,
                data(issueCoupon(admin, source, percent).andExpect(status().isOk()))
                        .get("usedOrder")
                        .asText());
    }

    @Test
    @Sql({
        "classpath:fixtures/demo.sql",
        "classpath:fixtures/demo_equipment.sql",
        "classpath:fixtures/demo_admin.sql"
    })
    void tiedSavingsPreferEarliestExpiryThenLowestIdAcrossTypes(@Autowired AdminTokens admins)
            throws Exception {
        String source = endedCouponOrder(101);
        String admin = couponAdmin(admins);
        ObjectNode percent =
                couponTerms("较晚到期").put("couponType", "DISCOUNT").put("payPercent", 80);
        issueCoupon(admin, source, percent).andExpect(status().isOk());
        JsonNode fixed =
                data(
                        issueCoupon(
                                        admin,
                                        source,
                                        couponTerms("较早发放").put("amount", 4).put("validDays", 1))
                                .andExpect(status().isOk()));
        JsonNode tied =
                data(
                        issueCoupon(
                                        admin,
                                        source,
                                        couponTerms("同刻到期")
                                                .put("couponType", "DISCOUNT")
                                                .put("payPercent", 80))
                                .andExpect(status().isOk()));
        db.update(
                "UPDATE charge_owner_coupon SET expires_ms=? WHERE coupon_no=?",
                fixed.get("expiresAt").asLong(),
                tied.get("couponNo").asText());
        issueCoupon(
                        admin,
                        source,
                        couponTerms("未满门槛")
                                .put("minimumAmount", "20.01")
                                .put("couponType", "DISCOUNT")
                                .put("payPercent", 1))
                .andExpect(status().isOk());
        for (String expected : Arrays.asList("较早发放", "同刻到期", "较晚到期")) {
            String order = endedCouponOrder(121.053);
            bills.settle(order);
            assertEquals(expected, couponBill(order).get("couponName").asText());
        }
    }

    @Test
    @Sql({
        "classpath:fixtures/demo.sql",
        "classpath:fixtures/demo_equipment.sql",
        "classpath:fixtures/demo_admin.sql"
    })
    void concurrentSmallBillsRoundPayableAndLeaveZeroSavingCouponUnused(
            @Autowired AdminTokens admins) throws Exception {
        String source = endedCouponOrder(101);
        String admin = couponAdmin(admins);
        issueCoupon(
                        admin,
                        source,
                        couponTerms("五折").put("couponType", "DISCOUNT").put("payPercent", 50))
                .andExpect(status().isOk());
        issueCoupon(
                        admin,
                        source,
                        couponTerms("九九折").put("couponType", "DISCOUNT").put("payPercent", 99))
                .andExpect(status().isOk());
        List<String> orders = Arrays.asList(endedCouponOrder(100.053), endedCouponOrder(100.053));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Void>> results = new ArrayList<>();
            for (String order : orders)
                results.add(
                        pool.submit(
                                () -> {
                                    start.await();
                                    bills.settle(order);
                                    return null;
                                }));
            start.countDown();
            for (Future<Void> result : results) result.get(10, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        Set<Double> payables = new HashSet<>();
        for (String order : orders) {
            bills.settle(order);
            JsonNode bill = couponBill(order);
            payables.add(bill.get("payable").asDouble());
            assertEquals(
                    bill.get("couponName").isNull() ? 0.00 : 0.02,
                    bill.get("discountAmount").asDouble());
        }
        assertEquals(new HashSet<>(Arrays.asList(0.03, 0.05)), payables);
        assertEquals(
                1,
                db.queryForObject(
                        "SELECT COUNT(*) FROM charge_owner_coupon WHERE pay_percent=99 AND used_order IS NULL",
                        Integer.class));
    }
}
