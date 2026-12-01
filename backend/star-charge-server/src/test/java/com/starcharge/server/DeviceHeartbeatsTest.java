package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.DeviceHeartbeats;
import com.starcharge.server.security.AdminTokens;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

@SpringBootTest(
        properties = {
            "spring.datasource.url=${HEARTBEAT_IT_DB_URL:jdbc:h2:mem:deviceheart;MODE=MySQL;DB_CLOSE_DELAY=-1}",
            "spring.datasource.username=${HEARTBEAT_IT_DB_USER:sa}",
            "spring.datasource.password=${HEARTBEAT_IT_DB_PASSWORD:}"
        })
@AutoConfigureMockMvc
@Sql({
    "classpath:fixtures/demo.sql",
    "classpath:fixtures/demo_admin.sql",
    "classpath:fixtures/demo_equipment.sql"
})
class DeviceHeartbeatsTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;
    @Autowired DeviceHeartbeats heartbeats;
    private static final String CODE = "DEMO_A-PILE-01";
    private String devicePath, scan, auth, key, alarms;
    private long stationId;

    @BeforeEach
    void setUp() throws Exception {
        db.update("DELETE FROM device_alarm_record");
        db.update("DELETE FROM device_alarm");
        stationId = db.queryForObject("SELECT station_id FROM charge_device WHERE device_code=?", Long.class, CODE);
        alarms = "/api/v1/admin/stations/" + stationId + "/device-alarms";
        devicePath =
                "/api/v1/admin/stations/"
                        + stationId
                        + "/devices/"
                        + db.queryForObject(
                                "SELECT id FROM charge_device WHERE device_code=?",
                                Long.class,
                                CODE);
        scan =
                "/api/v1/scan/guns/"
                        + db.queryForObject(
                                "SELECT qr_token FROM charge_gun g JOIN charge_device d ON"
                                    + " d.id=g.device_id WHERE d.device_code=?",
                                String.class,
                                CODE);
        auth = auth("demo_admin_a");
        key = rotate();
    }

    private String auth(String name) {
        return "Bearer "
                + tokens.issue(
                        db.queryForObject(
                                "SELECT id FROM sys_admin WHERE username=?", Long.class, name));
    }

    private String rotate() throws Exception {
        return json.readTree(
                        http.perform(
                                        post(devicePath + "/heartbeat-key")
                                                .header("Authorization", auth))
                                .andExpect(status().isOk())
                                .andExpect(header().string("Cache-Control", "no-store"))
                                .andReturn()
                                .getResponse()
                                .getContentAsByteArray())
                .at("/data/key")
                .asText();
    }

    private ResultActions report(String secret, String device, long at, boolean online, String guns)
            throws Exception {
        String body = "{\"reportedAt\":" + at + ",\"online\":" + online + ",\"guns\":" + guns + "}";
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(Base64.getDecoder().decode(secret), "HmacSHA256"));
        String signature =
                Base64.getEncoder()
                        .encodeToString(
                                mac.doFinal(
                                        (device + "\n" + body).getBytes(StandardCharsets.UTF_8)));
        return http.perform(
                post("/api/v1/device-events/" + device + "/heartbeat")
                        .header("X-Device-Signature", signature)
                        .contentType("application/json")
                        .content(body));
    }

    @Test
    void orderedSnapshotsAreAtomicAndExpireAcrossReaders() throws Exception {
        long now = System.currentTimeMillis();
        String idle = "{\"01\":\"IDLE\"}", fault = "{\"01\":\"FAULT\"}";
        report(key, CODE, now, true, idle)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.applied").value(true));
        report(key, CODE, now, true, fault).andExpect(jsonPath("$.data.applied").value(false));
        report(key, CODE, now - 1, false, "{}").andExpect(jsonPath("$.data.applied").value(false));
        report(key, CODE, now + 1, true, "{\"missing\":\"IDLE\"}")
                .andExpect(status().isBadRequest());
        report(key, CODE, now + 1, true, "{\"99\":\"IDLE\"}").andExpect(status().isBadRequest());
        http.perform(get(scan))
                .andExpect(jsonPath("$.data.connectionStatus").value("ONLINE"))
                .andExpect(jsonPath("$.data.gunStatus").value("IDLE"));
        http.perform(get(devicePath).header("Authorization", auth))
                .andExpect(jsonPath("$.data.lastHeartbeatAt").exists())
                .andExpect(jsonPath("$.data.heartbeatKey").doesNotExist());
        db.update(
                "UPDATE charge_device SET heartbeat_until=TIMESTAMPADD(SECOND,-1,CURRENT_TIMESTAMP)"
                    + " WHERE device_code=?",
                CODE);
        http.perform(get(scan))
                .andExpect(jsonPath("$.data.connectionStatus").value("OFFLINE"))
                .andExpect(jsonPath("$.data.gunStatus").value("UNKNOWN"));
        http.perform(get(devicePath + "/guns").header("Authorization", auth))
                .andExpect(jsonPath("$.data.items[0].gunStatus").value("UNKNOWN"));
        report(key, CODE, now + 2, true, fault).andExpect(jsonPath("$.data.applied").value(true));
        http.perform(get(scan)).andExpect(jsonPath("$.data.gunStatus").value("FAULT"));
        report(key, CODE, now + 3, false, "{}").andExpect(jsonPath("$.data.applied").value(true));
        http.perform(get(scan)).andExpect(jsonPath("$.data.connectionStatus").value("OFFLINE"));
    }

    @Test
    void verifiesDeviceAndOperatorScopeAndRejectsStaleCredentials() throws Exception {
        http.perform(
                        post(devicePath + "/heartbeat-key")
                                .header("Authorization", auth("demo_admin_b")))
                .andExpect(status().isNotFound());
        long now = System.currentTimeMillis();
        report(key, "DEMO_B-PILE-01", now, true, "{}").andExpect(status().isUnauthorized());
        report(key, CODE, now - 60000, true, "{}").andExpect(status().isBadRequest());
        report(key, CODE, now + 60000, true, "{}").andExpect(status().isBadRequest());
        assertNotEquals(key, rotate());
        report(key, CODE, now, true, "{}").andExpect(status().isUnauthorized());
    }

    @Test
    void keepsOneFaultUntilConfirmedRecoveryAndThenRecordsANewIncident() throws Exception {
        long now = System.currentTimeMillis();
        String fault = "{\"01\":\"FAULT\"}";
        report(key, CODE, now, true, fault).andExpect(status().isOk());
        report(key, CODE, now, true, fault).andExpect(jsonPath("$.data.applied").value(false));
        report(key, CODE, now + 1, true, fault).andExpect(status().isOk());
        long alarm = alarmId("GUN_FAULT");
        report(key, CODE, now + 2, true, "{}").andExpect(status().isOk());
        report(key, CODE, now + 3, true, "{\"01\":\"UNKNOWN\"}").andExpect(status().isOk());
        act(alarm, auth, "CLOSE", "等待设备核验").andExpect(status().isOk());
        report(key, CODE, now + 4, true, fault).andExpect(status().isOk());
        http.perform(get(alarms + "?kind=GUN_FAULT").header("Authorization", auth))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].severity").value("CRITICAL"))
                .andExpect(jsonPath("$.data.items[0].state").value("CLOSED"))
                .andExpect(jsonPath("$.data.items[0].recoveredAt").isEmpty());
        report(key, CODE, now + 5, true, "{\"01\":\"IDLE\"}").andExpect(status().isOk());
        report(key, CODE, now + 6, true, fault).andExpect(status().isOk());
        String after = json.readTree(http.perform(get(alarms + "?kind=GUN_FAULT&size=1").header("Authorization", auth))
                .andExpect(jsonPath("$.data.items[0].state").value("OPEN"))
                .andReturn().getResponse().getContentAsByteArray()).at("/data/nextBeforeId").asText();
        http.perform(get(alarms + "?kind=GUN_FAULT&beforeId=" + after).header("Authorization", auth))
                .andExpect(jsonPath("$.data.items[0].id").value(String.valueOf(alarm)))
                .andExpect(jsonPath("$.data.items[0].recoveredAt").isNumber());
    }

    @Test
    void detectsOnlyObservedOfflineTransitionsAndRecoversOnReconnect() throws Exception {
        long now = System.currentTimeMillis();
        report(key, CODE, now, false, "{}").andExpect(status().isOk());
        assertEquals(0L, countAlarms());
        report(key, CODE, now + 1, true, "{}").andExpect(status().isOk());
        db.update("UPDATE charge_device SET heartbeat_until=TIMESTAMPADD(SECOND,-1,CURRENT_TIMESTAMP) WHERE device_code=?", CODE);
        heartbeats.expire();
        heartbeats.expire();
        assertEquals(1L, countAlarms());
        long first = alarmId("OFFLINE");
        http.perform(get(alarms + "/" + first).header("Authorization", auth))
                .andExpect(jsonPath("$.data.alarm.source").value("HEARTBEAT_TIMEOUT"));
        report(key, CODE, now + 2, false, "{}").andExpect(status().isOk());
        assertEquals(1L, countAlarms());
        report(key, CODE, now + 3, true, "{}").andExpect(status().isOk());
        report(key, CODE, now + 4, false, "{}").andExpect(status().isOk());
        assertEquals(2L, countAlarms());
        http.perform(get(alarms).header("Authorization", auth))
                .andExpect(jsonPath("$.data.items[0].source").value("DEVICE_REPORT"))
                .andExpect(jsonPath("$.data.items[0].severity").value("WARNING"))
                .andExpect(jsonPath("$.data.items[1].recoveredAt").isNumber());
    }

    @Test
    void scopesActionsToTheStationAndRecordsEachTransitionOnce() throws Exception {
        long now = System.currentTimeMillis();
        report(key, CODE, now, true, "{\"01\":\"FAULT\"}").andExpect(status().isOk());
        long alarm = alarmId("GUN_FAULT");
        String foreign = auth("demo_admin_b");
        long foreignStation = db.queryForObject("SELECT station_id FROM charge_device WHERE device_code='DEMO_B-PILE-01'", Long.class);
        http.perform(get(alarms)).andExpect(status().isUnauthorized());
        http.perform(get(alarms).header("Authorization", foreign)).andExpect(status().isNotFound());
        http.perform(get("/api/v1/admin/stations/" + foreignStation + "/device-alarms/" + alarm)
                .header("Authorization", foreign)).andExpect(status().isNotFound());
        act(alarm, foreign, "CLOSE", "外租户").andExpect(status().isNotFound());
        act(alarm, auth, "PROCESS", " ").andExpect(status().isBadRequest());
        db.update("INSERT INTO sys_admin(username,password_hash) VALUES('alarm_manager','fixture')");
        long manager = db.queryForObject("SELECT id FROM sys_admin WHERE username='alarm_manager'", Long.class);
        db.update("INSERT INTO sys_admin_tenant SELECT ?,tenant_id FROM charge_station WHERE id=?", manager, stationId);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,s.tenant_id,r.id FROM charge_station s"
                + " JOIN sys_role r ON r.role_code='STATION_MANAGER' WHERE s.id=?", manager, stationId);
        db.update("INSERT INTO sys_admin_station SELECT ?,tenant_id,id FROM charge_station WHERE id=?", manager, stationId);
        act(alarm, auth("alarm_manager"), "PROCESS", " 已通知维修 ").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.alarm.state").value("PROCESSING"))
                .andExpect(jsonPath("$.data.records[0].actor").value("alarm_manager"))
                .andExpect(jsonPath("$.data.records[0].note").value("已通知维修"));
        act(alarm, auth, "PROCESS", "重复处理").andExpect(status().isConflict());
        act(alarm, auth, "CLOSE", "已登记处理结果").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.alarm.state").value("CLOSED"))
                .andExpect(jsonPath("$.data.records[1].action").value("CLOSE"));
        act(alarm, auth, "CLOSE", "重复关闭").andExpect(status().isConflict());
        http.perform(get(alarms + "?state=OPEN").header("Authorization", auth))
                .andExpect(jsonPath("$.data.items").isEmpty());
    }

    private long alarmId(String kind) {
        return db.queryForObject("SELECT id FROM device_alarm WHERE kind=? AND active_slot=1", Long.class, kind);
    }

    private long countAlarms() {
        return db.queryForObject("SELECT COUNT(*) FROM device_alarm", Long.class);
    }

    private ResultActions act(long alarm, String admin, String action, String note) throws Exception {
        return http.perform(post(alarms + "/" + alarm + "/actions").header("Authorization", admin)
                .contentType("application/json")
                .content(json.createObjectNode().put("action", action).put("note", note).toString()));
    }
}
