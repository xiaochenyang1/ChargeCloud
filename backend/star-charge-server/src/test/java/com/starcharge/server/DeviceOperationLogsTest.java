package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    "spring.datasource.url=${DEVICE_LOG_IT_DB_URL:jdbc:h2:mem:deviceOperationLogs;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${DEVICE_LOG_IT_DB_USER:sa}",
    "spring.datasource.password=${DEVICE_LOG_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class DeviceOperationLogsTest {
    private static final String DAY = "2026-02-02", DEVICE = "DEMO_A-PILE-01", OTHER = "DEMO_A-PILE-02", FOREIGN = "DEMO_B-PILE-01";
    private static final long MIDNIGHT = LocalDate.parse(DAY).atStartOfDay().toInstant(ZoneOffset.ofHours(8)).toEpochMilli();
    private static final String RAW = "opaque-private-device-evidence";
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    private long station, foreignStation, otherLocalStation, operator, outsider, manager;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        fixtures.setSqlScriptEncoding("UTF-8");
        for (String script : new String[] {"demo.sql", "demo_equipment.sql", "demo_admin.sql"}) {
            fixtures.addScript(new ClassPathResource("fixtures/" + script));
        }
        fixtures.execute(source);
        station = number("SELECT station_id FROM charge_device WHERE device_code=?", DEVICE);
        foreignStation = number("SELECT station_id FROM charge_device WHERE device_code=?", FOREIGN);
        otherLocalStation = number("SELECT id FROM charge_station WHERE station_code='DRAFT' AND tenant_id="
                + "(SELECT tenant_id FROM charge_device WHERE device_code=?)", DEVICE);
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "device_log_manager";
        credentials.password = "Device-Log-Manager-2026";
        managers.createManager(operator, station, credentials);
        manager = number("SELECT id FROM sys_admin WHERE username=?", credentials.username);
        db.update("INSERT INTO charge_device(tenant_id,station_id,device_code,name) "
                + "SELECT tenant_id,station_id,?,'日志测试桩' FROM charge_device WHERE device_code=?", OTHER, DEVICE);
        db.update("INSERT INTO charge_gun(device_id,gun_no,connector_type,max_power_kw,qr_token) "
                + "SELECT id,'02','DC',60,? FROM charge_device WHERE device_code=?", id(90), OTHER);
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES ('13900006543','fixture')");
        start(1, DEVICE, MIDNIGHT, 3, true);
        stop(1, 11, MIDNIGHT + 2000, true, null);
        start(2, DEVICE, MIDNIGHT - 1, 0, false);
        stop(2, 1, MIDNIGHT, false, MIDNIGHT + 1000);
        start(3, OTHER, MIDNIGHT + 86400000 - 1, 0, false);
        start(4, DEVICE, MIDNIGHT + 86400000, 0, false);
        start(5, FOREIGN, MIDNIGHT + 3000, 0, false);
        receipt("start", 1, 1, MIDNIGHT + 10);
        receipt("start", 1, 2, MIDNIGHT + 20);
        receipt("stop", 11, 3, MIDNIGHT + 2010);
        receipt("stop", 1, 4, MIDNIGHT + 1020);
    }

    @Test
    void separatesDispatchAckAndCompletionAndReturnsOnlySafeSnapshotFields() throws Exception {
        String path = path(station);
        String response = query(path, manager, "action", "START", "deviceCode", DEVICE)
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].commandId").value(id(1)))
                .andExpect(jsonPath("$.data.items[0].orderNo").value(id(101)))
                .andExpect(jsonPath("$.data.items[0].sessionId").value(id(201)))
                .andExpect(jsonPath("$.data.items[0].deviceCode").value(DEVICE))
                .andExpect(jsonPath("$.data.items[0].gunNo").value("01"))
                .andExpect(jsonPath("$.data.items[0].requestedAt").value(DAY + "T00:00:00+08:00"))
                .andExpect(jsonPath("$.data.items[0].dispatchCount").value(3))
                .andExpect(jsonPath("$.data.items[0].lastDispatchAt").value(DAY + "T00:00:00.005+08:00"))
                .andExpect(jsonPath("$.data.items[0].acknowledged").value(true))
                .andExpect(jsonPath("$.data.items[0].receiptCount").value(2))
                .andExpect(jsonPath("$.data.items[0].lastReceiptAt").value(DAY + "T00:00:00.02+08:00"))
                .andExpect(jsonPath("$.data.items[0].stopCompletedAt").isEmpty())
                .andReturn().getResponse().getContentAsString();
        for (String hidden : new String[] {"evidence", "hash", "ownerId", "qrToken", "heartbeatKey", RAW}) {
            assertFalse(response.contains(hidden), hidden);
        }
        query(path, operator, "action", "STOP")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[0].acknowledged").value(true))
                .andExpect(jsonPath("$.data.items[0].receiptCount").value(1))
                .andExpect(jsonPath("$.data.items[0].stopCompletedAt").isEmpty())
                .andExpect(jsonPath("$.data.items[1].acknowledged").value(false))
                .andExpect(jsonPath("$.data.items[1].sessionId").value(id(202)))
                .andExpect(jsonPath("$.data.items[1].stopCompletedAt").value(DAY + "T00:00:01+08:00"));
    }

    @Test
    void ordersBothActionsAcrossPagesEvenWhenTimestampAndCommandIdMatch() throws Exception {
        String before = null;
        String[] actions = {"START", "STOP", "STOP", "START"};
        int[] ids = {3, 11, 1, 1};
        for (int index = 0; index < actions.length; index++) {
            String body = (before == null ? query(path(station), operator, "size", "1")
                    : query(path(station), operator, "size", "1", "before", before))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                    .andExpect(jsonPath("$.data.items[0].action").value(actions[index]))
                    .andExpect(jsonPath("$.data.items[0].commandId").value(id(ids[index])))
                    .andReturn().getResponse().getContentAsString();
            before = json.readTree(body).at("/data/nextBefore").asText(null);
        }
        assertEquals(null, before);
        query(path(station), operator, "deviceCode", OTHER).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].lastDispatchAt").isEmpty())
                .andExpect(jsonPath("$.data.items[0].receiptCount").value(0))
                .andExpect(jsonPath("$.data.items[0].lastReceiptAt").isEmpty());
    }

    @Test
    void isolatesTenantsAndStationAssignmentsBeforeReadingDeviceHistory() throws Exception {
        http.perform(get(path(station)).param("from", DAY).param("to", DAY)).andExpect(status().isUnauthorized());
        query(path(station), outsider).andExpect(status().isNotFound());
        query(path(foreignStation), operator).andExpect(status().isNotFound());
        query(path(otherLocalStation), manager).andExpect(status().isNotFound());
        query(path(station), manager, "deviceCode", FOREIGN).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items").isEmpty());
        query(path(otherLocalStation), operator).andExpect(status().isOk()).andExpect(jsonPath("$.data.items").isEmpty());
        query(path(foreignStation), outsider).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].deviceCode").value(FOREIGN));
    }

    @Test
    void validatesCalendarRangeActionPageSizeAndCursor() throws Exception {
        String path = path(station);
        http.perform(get(path).header("Authorization", authorization(operator)).param("from", DAY).param("to", "2026-03-04"))
                .andExpect(status().isOk());
        http.perform(get(path).header("Authorization", authorization(operator)).param("from", DAY).param("to", "2026-03-05"))
                .andExpect(status().isBadRequest());
        http.perform(get(path).header("Authorization", authorization(operator)).param("from", "2026-02-03").param("to", DAY))
                .andExpect(status().isBadRequest());
        query(path, operator, "action", "RESTART").andExpect(status().isBadRequest());
        query(path, operator, "size", "101").andExpect(status().isBadRequest());
        query(path, operator, "before", "999999999999999999999:" + id(1) + ":STOP").andExpect(status().isBadRequest());
        query(path, operator, "before", "broken").andExpect(status().isBadRequest());
    }

    @Test
    void leavesCommandsOrdersAndReceiptsUnchangedAndOffersNoWriteMethod() throws Exception {
        String[] tables = {"charge_order", "charge_start_command", "charge_stop_command", "charge_start_receipt", "charge_stop_receipt"};
        for (String table : tables) {
            String sql = "SELECT * FROM " + table;
            Object before = db.queryForList(sql);
            query(path(station), operator).andExpect(status().isOk());
            assertEquals(before, db.queryForList(sql));
        }
        http.perform(post(path(station)).header("Authorization", authorization(operator))).andExpect(status().isMethodNotAllowed());
    }

    private ResultActions query(String path, long actor, String... params) throws Exception {
        MockHttpServletRequestBuilder request = get(path).header("Authorization", authorization(actor)).param("from", DAY).param("to", DAY);
        for (int index = 0; index < params.length; index += 2) request.param(params[index], params[index + 1]);
        return http.perform(request);
    }

    private String authorization(long actor) { return "Bearer " + tokens.issue(actor); }
    private String path(long id) { return "/api/v1/admin/stations/" + id + "/device-operation-logs"; }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
    private static String id(int value) { return String.format(Locale.ROOT, "11111111-0000-0000-0000-%012d", value); }

    private void start(int command, String device, long time, int dispatches, boolean acknowledged) {
        db.update("INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,"
                + "station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms) "
                + "SELECT ?,u.id,?,d.station_id,d.tenant_id,d.id,g.id,'站点快照',d.device_code,g.gun_no,g.qr_token,"
                + "1,'FLAT',1,0,'VERIFYING',? FROM charge_gun g JOIN charge_device d ON d.id=g.device_id "
                + "JOIN charge_owner u ON u.phone='13900006543' WHERE d.device_code=?", id(100 + command), id(300 + command), time, device);
        db.update("INSERT INTO charge_start_command(command_id,order_no,session_id,expires_ms,last_dispatch_ms,dispatch_count,acknowledged) "
                + "VALUES(?,?,?,?,?,?,?)", id(command), id(100 + command), id(200 + command), time + 60000,
                dispatches == 0 ? 0 : time + 5, dispatches, acknowledged);
    }

    private void stop(int order, int command, long time, boolean acknowledged, Long completed) {
        db.update("INSERT INTO charge_stop_command(command_id,order_no,requested_ms,expires_ms,last_dispatch_ms,dispatch_count,acknowledged,completed_ms) "
                + "VALUES(?,?,?,?,?,?,?,?)", id(command), id(100 + order), time, time + 60000, time + 5, 2, acknowledged, completed);
    }

    private void receipt(String type, int command, int hash, long time) {
        db.update("INSERT INTO charge_" + type + "_receipt(command_id,evidence_hash,received_ms,evidence) VALUES(?,?,?,?)",
                id(command), String.format(Locale.ROOT, "%064d", hash), time, RAW);
    }
}
