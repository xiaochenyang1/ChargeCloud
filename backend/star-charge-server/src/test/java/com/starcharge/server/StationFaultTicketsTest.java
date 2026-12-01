package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.starcharge.server.security.AdminTokens;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {
    "spring.datasource.url=${FAULT_TICKETS_IT_DB_URL:jdbc:h2:mem:faultTickets;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${FAULT_TICKETS_IT_DB_USER:sa}",
    "spring.datasource.password=${FAULT_TICKETS_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@Sql({"classpath:fixtures/demo.sql", "classpath:fixtures/demo_admin.sql", "classpath:fixtures/demo_equipment.sql"})
class StationFaultTicketsTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;

    private long station, otherStation, device, alarm, otherAlarm, operator, outsider, manager, unassigned, disabled;

    @BeforeEach
    void fixtures() {
        for (String table : Arrays.asList("station_fault_ticket_record", "station_fault_ticket", "device_alarm_record", "device_alarm"))
            db.update("DELETE FROM " + table);
        device = device("DEMO_A");
        long otherDevice = device("DEMO_B");
        station = stationOf(device);
        otherStation = stationOf(otherDevice);
        alarm = alarm(device, 1000, false);
        otherAlarm = alarm(otherDevice, 1000, false);
        db.update("UPDATE charge_gun SET gun_status='FAULT' WHERE device_id=?", device);
        operator = admin("demo_admin_a");
        outsider = admin("demo_admin_b");
        manager = manager("ticket_manager", true, true);
        unassigned = manager("ticket_unassigned", false, true);
        disabled = manager("ticket_disabled", true, false);
    }

    @Test
    void ticketRunsFromAlarmThroughReturnAndAcceptanceWithoutRecoveringFault() throws Exception {
        JsonNode created = create(station, manager, alarm, "排查枪位", 200);
        String id = created.at("/ticket/id").asText(), path = path(station) + "/" + id;
        assertEquals("OPEN", created.at("/ticket/state").asText());
        assertEquals("ticket_manager", created.at("/records/0/actor").asText());
        assertEquals("排查枪位", create(station, operator, alarm, "不要覆盖", 200).at("/records/0/note").asText());
        JsonNode alert = call(get("/api/v1/admin/stations/" + station + "/device-alarms/" + alarm), operator, null, 200);
        assertEquals(id, alert.path("faultTicketId").asText());
        assertEquals("GUN_FAULT", created.at("/ticket/alarmKind").asText());
        act(path, operator, "ACCEPT", 1, null, 409);
        act(path, operator, "ASSIGN", 1, null, 400);
        JsonNode assigned = act(path, operator, "ASSIGN", 1, manager, 200);
        assertEquals("ASSIGNED", assigned.at("/ticket/state").asText());
        assertEquals("ticket_manager", assigned.at("/records/1/assignee").asText());
        assertFalse(strings(assigned.path("availableActions")).contains("SUBMIT"));
        assertTrue(strings(call(get(path), manager, null, 200).path("availableActions")).contains("SUBMIT"));
        act(path, operator, "SUBMIT", 2, null, 403);
        act(path, manager, "SUBMIT", 2, operator, 400);
        act(path, manager, "SUBMIT", 2, null, 200);
        act(path, operator, "RETURN", 3, null, 200);
        act(path, manager, "SUBMIT", 2, null, 409);
        act(path, manager, "SUBMIT", 4, null, 200);
        JsonNode accepted = act(path, operator, "ACCEPT", 5, null, 200);
        assertEquals("ACCEPTED", accepted.at("/ticket/state").asText());
        assertEquals(6, accepted.at("/ticket/revision").asInt());
        assertEquals(6, accepted.path("records").size());
        assertTrue(accepted.path("availableActions").isEmpty());
        act(path, operator, "ASSIGN", 6, operator, 409);
        assertEquals(alert, call(get("/api/v1/admin/stations/" + station + "/device-alarms/" + alarm), operator, null, 200));
        assertEquals("FAULT", db.queryForObject("SELECT gun_status FROM charge_gun WHERE device_id=?", String.class, device));
    }

    @Test
    void scopesReadsAndWritesAndRevalidatesAssigneeGrants() throws Exception {
        call(get(path(station)), 0, null, 401);
        call(get(path(station)), outsider, null, 404);
        call(get(path(station)), unassigned, null, 404);
        create(station, outsider, alarm, "无权", 404);
        create(station, operator, otherAlarm, "外站告警", 404);
        create(station, operator, alarm, " ", 400);
        JsonNode first = create(station, operator, alarm, "第一张", 200);
        String id = first.at("/ticket/id").asText();
        String path = path(station) + "/" + id;
        assertEquals(new HashSet<>(Arrays.asList("demo_admin_a", "ticket_manager")), usernames(first.path("assignees")));
        call(get(path(otherStation) + "/" + id), outsider, null, 404);
        act(path, outsider, "ASSIGN", 1, outsider, 404);
        for (long ineligible : Arrays.asList(outsider, unassigned, disabled)) act(path, operator, "ASSIGN", 1, ineligible, 404);
        act(path, operator, "ASSIGN", 1, manager, 200);
        db.update("DELETE FROM sys_admin_station WHERE admin_id=? AND station_id=?", manager, station);
        act(path, manager, "SUBMIT", 2, null, 404);
        assertEquals("demo_admin_a", act(path, operator, "ASSIGN", 2, operator, 200).at("/ticket/assignee").asText());
        long secondAlarm = alarm(device, 2000, true);
        JsonNode second = create(station, operator, secondAlarm, "第二张", 200);
        create(otherStation, outsider, otherAlarm, "其他租户", 200);
        JsonNode page = call(get(path(station)).param("size", "1"), operator, null, 200);
        assertEquals(second.at("/ticket/id"), page.at("/items/0/id"));
        JsonNode next = call(get(path(station)).param("size", "1").param("beforeId", page.path("nextBeforeId").asText()), operator, null, 200);
        assertEquals(id, next.at("/items/0/id").asText());
        assertTrue(next.path("nextBeforeId").isNull());
        assertEquals(id, call(get(path(station)).param("state", "ASSIGNED"), operator, null, 200).at("/items/0/id").asText());
    }

    @Test
    void concurrentRetriesCreateOnceAndCompetingUpdatesAppendOnlyOneRevision() throws Exception {
        ExecutorService workers = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch createGate = new CountDownLatch(1);
            Future<JsonNode> first = workers.submit(() -> {
                createGate.await();
                return create(station, operator, alarm, "首个请求", 200);
            });
            Future<JsonNode> second = workers.submit(() -> {
                createGate.await();
                return create(station, manager, alarm, "重复请求", 200);
            });
            createGate.countDown();
            JsonNode result = first.get(8, TimeUnit.SECONDS);
            assertEquals(result.at("/ticket/id"), second.get(8, TimeUnit.SECONDS).at("/ticket/id"));
            String path = path(station) + "/" + result.at("/ticket/id").asText();
            CountDownLatch editGate = new CountDownLatch(1);
            Future<Integer> toManager = workers.submit(() -> assignStatus(editGate, path, manager));
            Future<Integer> toOperator = workers.submit(() -> assignStatus(editGate, path, operator));
            editGate.countDown();
            assertEquals(new HashSet<>(Arrays.asList(200, 409)), new HashSet<>(Arrays.asList(
                    toManager.get(8, TimeUnit.SECONDS), toOperator.get(8, TimeUnit.SECONDS))));
            assertEquals(2, call(get(path), operator, null, 200).path("records").size());
        } finally {
            workers.shutdownNow();
        }
    }

    private int assignStatus(CountDownLatch gate, String path, long target) throws Exception {
        gate.await();
        return http.perform(post(path + "/actions").header("Authorization", "Bearer " + tokens.issue(operator))
                .contentType("application/json").content(action("ASSIGN", 1, target).toString())).andReturn().getResponse().getStatus();
    }

    private long device(String tenant) {
        return db.queryForObject("SELECT id FROM charge_device WHERE device_code=?", Long.class, tenant + "-PILE-01");
    }

    private long stationOf(long target) {
        return db.queryForObject("SELECT station_id FROM charge_device WHERE id=?", Long.class, target);
    }

    private long alarm(long equipment, long opened, boolean recovered) {
        db.update("INSERT INTO device_alarm(device_id,gun_no,kind,source,opened_ms,recovered_ms,active_slot)"
                        + " VALUES(?,'01','GUN_FAULT','DEVICE_REPORT',?,?,?)",
                equipment, opened, recovered ? Long.valueOf(opened + 10) : null, recovered ? null : 1);
        return db.queryForObject("SELECT id FROM device_alarm WHERE device_id=? AND opened_ms=?", Long.class, equipment, opened);
    }

    private long admin(String username) {
        return db.queryForObject("SELECT id FROM sys_admin WHERE username=?", Long.class, username);
    }

    private long manager(String username, boolean granted, boolean enabled) {
        db.update("INSERT INTO sys_admin(username,password_hash,enabled) SELECT ?,'fixture',?"
                + " WHERE NOT EXISTS (SELECT 1 FROM sys_admin WHERE username=?)", username, enabled, username);
        long admin = admin(username);
        long tenant = db.queryForObject("SELECT tenant_id FROM charge_station WHERE id=?", Long.class, station);
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) SELECT ?,? WHERE NOT EXISTS"
                + " (SELECT 1 FROM sys_admin_tenant WHERE admin_id=? AND tenant_id=?)", admin, tenant, admin, tenant);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role"
                + " WHERE role_code='STATION_MANAGER' AND NOT EXISTS (SELECT 1 FROM sys_admin_role WHERE admin_id=? AND tenant_id=?)",
                admin, tenant, admin, tenant);
        db.update("DELETE FROM sys_admin_station WHERE admin_id=? AND station_id=?", admin, station);
        if (granted) db.update("INSERT INTO sys_admin_station(admin_id,tenant_id,station_id) VALUES(?,?,?)", admin, tenant, station);
        return admin;
    }

    private static String path(long target) {
        return "/api/v1/admin/stations/" + target + "/fault-tickets";
    }

    private Set<String> strings(JsonNode items) {
        Set<String> values = new HashSet<>();
        items.forEach(item -> values.add(item.asText()));
        return values;
    }

    private Set<String> usernames(JsonNode items) {
        Set<String> users = new HashSet<>();
        items.forEach(item -> users.add(item.path("username").asText()));
        return users;
    }

    private JsonNode create(long target, long actor, long source, String note, int status) throws Exception {
        return call(post(path(target)), actor, json.createObjectNode().put("alarmId", Long.toString(source)).put("note", note), status);
    }

    private ObjectNode action(String operation, int revision, Long target) {
        ObjectNode body = json.createObjectNode().put("action", operation).put("expectedRevision", revision).put("note", "本次处理说明");
        if (target != null) body.put("assigneeId", target.toString());
        return body;
    }

    private JsonNode act(String path, long actor, String operation, int revision, Long target, int status) throws Exception {
        return call(post(path + "/actions"), actor, action(operation, revision, target), status);
    }

    private JsonNode call(MockHttpServletRequestBuilder request, long actor, ObjectNode body, int expected) throws Exception {
        if (actor > 0) request.header("Authorization", "Bearer " + tokens.issue(actor));
        if (body != null) request.contentType("application/json").content(body.toString());
        return json.readTree(http.perform(request).andExpect(status().is(expected)).andReturn().getResponse().getContentAsByteArray()).path("data");
    }
}
