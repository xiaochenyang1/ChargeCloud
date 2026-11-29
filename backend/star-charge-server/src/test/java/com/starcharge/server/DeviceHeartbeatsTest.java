package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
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
            "spring.datasource.url=jdbc:h2:mem:deviceheart;MODE=MySQL;DB_CLOSE_DELAY=-1",
            "spring.datasource.username=sa",
            "spring.datasource.password="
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
    private static final String CODE = "DEMO_A-PILE-01";
    private String devicePath, scan, auth, key;

    @BeforeEach
    void setUp() throws Exception {
        devicePath =
                "/api/v1/admin/stations/"
                        + db.queryForObject(
                                "SELECT station_id FROM charge_device WHERE device_code=?",
                                Long.class,
                                CODE)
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
}
