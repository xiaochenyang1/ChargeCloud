package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.OperatorController;
import com.starcharge.server.admin.StationManagementService;
import com.starcharge.server.security.AdminTokens;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {
    "spring.datasource.url=${RUNTIME_IT_DB_URL:jdbc:h2:mem:deviceRuntimeHistory;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${RUNTIME_IT_DB_USER:sa}",
    "spring.datasource.password=${RUNTIME_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DeviceRuntimeHistoryTest {
    private static final String DAY = "2026-02-02";
    private static final String LOCAL = "DEMO_A-PILE-01", FOREIGN = "DEMO_B-PILE-01";
    private static final long START = LocalDate.parse(DAY).atStartOfDay().toInstant(ZoneOffset.ofHours(8)).toEpochMilli();
    private static final long END = START + 86400000;
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    private long station, device, foreignStation, foreignDevice, emptyDevice, operator, outsider, manager;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        fixtures.setSqlScriptEncoding("UTF-8");
        for (String script : new String[] {"demo.sql", "demo_equipment.sql", "demo_admin.sql"}) {
            fixtures.addScript(new ClassPathResource("fixtures/" + script));
        }
        fixtures.execute(source);
        device = number("SELECT id FROM charge_device WHERE device_code=?", LOCAL);
        foreignDevice = number("SELECT id FROM charge_device WHERE device_code=?", FOREIGN);
        station = number("SELECT station_id FROM charge_device WHERE id=?", device);
        foreignStation = number("SELECT station_id FROM charge_device WHERE id=?", foreignDevice);
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        db.update("INSERT INTO charge_device(tenant_id,station_id,device_code,name) "
                + "SELECT tenant_id,station_id,'OTHER-PILE','另一设备' FROM charge_device WHERE id=?", device);
        emptyDevice = number("SELECT id FROM charge_device WHERE device_code='OTHER-PILE'");
        db.update("INSERT INTO charge_gun(device_id,gun_no,connector_type,max_power_kw,qr_token) VALUES(?,'02','DC',60,?)", device, key(99));
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "history_manager";
        credentials.password = "Runtime-History-2026";
        managers.createManager(operator, station, credentials);
        manager = number("SELECT id FROM sys_admin WHERE username=?", credentials.username);

        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES ('13900006543','fixture')");
        order(1, device, "01", START, END - 1);
        order(2, device, "02", START - 10, START + 1);
        order(3, device, "01", END, null);
        order(4, foreignDevice, "01", START, END - 1);
        sample(1, START, true);
        sample(2, START, true);
        sample(1, START + 5, false);
        sample(4, START, true);
        db.update("INSERT INTO device_alarm(device_id,gun_no,kind,source,state,opened_ms,recovered_ms,active_slot) "
                + "VALUES(?,'','OFFLINE','HEARTBEAT_TIMEOUT','CLOSED',?,?,NULL)", device, START - 1, START);
        db.update("INSERT INTO device_alarm(device_id,gun_no,kind,source,state,opened_ms) "
                + "VALUES(?,'02','GUN_FAULT','DEVICE_REPORT','CLOSED',?)", device, START);
        db.update("INSERT INTO device_alarm(device_id,gun_no,kind,source,opened_ms,recovered_ms,active_slot,order_no,session_id,command_key,verification) "
                + "VALUES(?,'01','STOP_TIMEOUT','COMMAND_TIMEOUT',?,?,NULL,?,?,?,'ENDED')",
                device, START + 2, END - 1, key(101), key(201), key(401));
    }

    @Test
    void combinesOnlyObservedEventsAndKeepsAlarmEvidenceSeparate() throws Exception {
        String body = query(station, device, manager)
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.deviceCode").value(LOCAL))
                .andExpect(jsonPath("$.data.items.length()").value(9))
                .andExpect(jsonPath("$.data.items[0].kind").value("ALARM_RESOLVED"))
                .andExpect(jsonPath("$.data.items[0].verification").value("ENDED"))
                .andExpect(jsonPath("$.data.items[1].kind").value("SESSION_ENDED"))
                .andExpect(jsonPath("$.data.items[2].kind").value("ALARM_OPENED"))
                .andExpect(jsonPath("$.data.items[2].verification").isEmpty())
                .andExpect(jsonPath("$.data.items[3].orderNo").value(key(102)))
                .andExpect(jsonPath("$.data.items[4].kind").value("ALARM_RESOLVED"))
                .andExpect(jsonPath("$.data.items[4].alarmKind").value("OFFLINE"))
                .andExpect(jsonPath("$.data.items[4].gunNo").isEmpty())
                .andExpect(jsonPath("$.data.items[5].alarmKind").value("GUN_FAULT"))
                .andExpect(jsonPath("$.data.items[6].meter.meterKwh").value(12.5))
                .andExpect(jsonPath("$.data.items[7].sessionId").value(key(201)))
                .andExpect(jsonPath("$.data.items[8].occurredAt").value(DAY + "T00:00:00+08:00"))
                .andReturn().getResponse().getContentAsString();
        for (String hidden : new String[] {"ownerId", "qrToken", "reason", "heartbeatKey", "commandKey", "epochMs", "sourceId"}) {
            assertFalse(body.contains(hidden), hidden);
        }
    }

    @Test
    void keysetPaginationDoesNotSkipSameTimeKindsOrSameTimeSamples() throws Exception {
        String[] expected = {"ALARM_RESOLVED", "SESSION_ENDED", "ALARM_OPENED", "SESSION_ENDED", "ALARM_RESOLVED",
                "ALARM_OPENED", "METER_SAMPLE", "METER_SAMPLE", "SESSION_STARTED"};
        String before = null;
        for (String kind : expected) {
            ResultActions page = before == null ? query(station, device, operator, "size", "1")
                    : query(station, device, operator, "size", "1", "before", before);
            String body = page.andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].kind").value(kind)).andReturn().getResponse().getContentAsString();
            before = json.readTree(body).at("/data/nextBefore").asText(null);
        }
        assertNull(before);
    }

    @Test
    void filtersByGroupAndGunAndDoesNotTreatManualCloseAsRecovery() throws Exception {
        query(station, device, operator, "group", "METER", "gunNo", "02").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].orderNo").value(key(102)));
        query(station, device, operator, "group", "ALARM", "gunNo", "02").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].kind").value("ALARM_OPENED"));
    }

    @Test
    void requiresStationGrantAndMatchingDeviceAndSeparatesOtherTenants() throws Exception {
        http.perform(get(path(station, device)).param("from", DAY).param("to", DAY)).andExpect(status().isUnauthorized());
        query(station, device, outsider).andExpect(status().isNotFound());
        query(station, foreignDevice, operator).andExpect(status().isNotFound());
        query(foreignStation, foreignDevice, manager).andExpect(status().isNotFound());
        query(station, emptyDevice, manager).andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        query(foreignStation, foreignDevice, outsider).andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(3));
    }

    @Test
    void rejectsInvalidFiltersAndDoesNotModifyBusinessTables() throws Exception {
        http.perform(get(path(station, device)).header("Authorization", auth(operator)).param("from", DAY).param("to", "2026-03-05"))
                .andExpect(status().isBadRequest());
        query(station, device, operator, "group", "UNKNOWN").andExpect(status().isBadRequest());
        query(station, device, operator, "before", START + ":METER_SAMPLE:0").andExpect(status().isBadRequest());
        query(station, device, operator, "size", "101").andExpect(status().isBadRequest());
        for (String table : new String[] {"charge_order", "charge_order_energy_record", "device_alarm"}) {
            String sql = "SELECT * FROM " + table + " ORDER BY id";
            Object before = db.queryForList(sql);
            query(station, device, operator).andExpect(status().isOk());
            assertEquals(before, db.queryForList(sql));
        }
        http.perform(post(path(station, device)).header("Authorization", auth(operator))).andExpect(status().isMethodNotAllowed());
    }

    private ResultActions query(long stationId, long deviceId, long actor, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(path(stationId, deviceId)).header("Authorization", auth(actor)).param("from", DAY).param("to", DAY);
        for (int index = 0; index < params.length; index += 2) request.param(params[index], params[index + 1]);
        return http.perform(request);
    }

    private static String path(long stationId, long deviceId) {
        return "/api/v1/admin/stations/" + stationId + "/devices/" + deviceId + "/runtime-history";
    }

    private String auth(long actor) { return "Bearer " + tokens.issue(actor); }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
    private static String key(int id) { return String.format(Locale.ROOT, "11111111-0000-0000-0000-%012d", id); }

    private void order(int id, long deviceId, String gun, long started, Long ended) {
        db.update("INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,"
                + "device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms,started_ms,ended_ms) "
                + "SELECT ?,u.id,?,d.station_id,d.tenant_id,d.id,g.id,'站点快照',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,"
                + "'AWAITING_REVIEW',?,?,? FROM charge_gun g JOIN charge_device d ON d.id=g.device_id "
                + "JOIN charge_owner u ON u.phone='13900006543' WHERE d.id=? AND g.gun_no=?",
                key(100 + id), key(300 + id), started - 50, started, ended, deviceId, gun);
        db.update("INSERT INTO charge_start_command(command_id,order_no,session_id,expires_ms) VALUES(?,?,?,?)",
                key(400 + id), key(100 + id), key(200 + id), started + 60000);
    }

    private void sample(int order, long time, boolean valid) {
        db.update("INSERT INTO charge_order_energy_record(order_no,sampled_ms,meter_kwh,power_kw,voltage_v,current_a,valid_reading) "
                + "VALUES(?,?,12.5,3.6,240,15,?)", key(100 + order), time, valid);
    }
}
