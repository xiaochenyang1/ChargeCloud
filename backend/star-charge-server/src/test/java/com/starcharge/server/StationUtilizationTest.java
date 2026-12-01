package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.FinancialReportController;
import com.starcharge.server.admin.OperatorController;
import com.starcharge.server.admin.StationManagementService;
import com.starcharge.server.security.AdminTokens;
import java.io.ByteArrayInputStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
    "spring.datasource.url=${STATION_UTIL_IT_DB_URL:jdbc:h2:mem:stationUtilization;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${STATION_UTIL_IT_DB_USER:sa}",
    "spring.datasource.password=${STATION_UTIL_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StationUtilizationTest {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long HOUR = 3600000;
    private static final String LEAP = "2024-02-29", TODAY = "2024-03-01", TOMORROW = "2024-03-02";
    private static final long AS_OF = midnight(TODAY) + 12 * HOUR;

    @TestConfiguration
    static class Time {
        @Bean @Primary Clock utilizationClock() { return Clock.fixed(Instant.ofEpochMilli(AS_OF), SHANGHAI); }
    }

    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired DataSource source;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    private long station, draft, foreignStation, operator, outsider, manager;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        fixtures.setSqlScriptEncoding("UTF-8");
        for (String script : new String[] {"demo", "demo_equipment", "demo_admin"})
            fixtures.addScript(new ClassPathResource("fixtures/" + script + ".sql"));
        fixtures.execute(source);
        long local = id("SELECT id FROM charge_device WHERE device_code='DEMO_A-PILE-01'");
        long foreign = id("SELECT id FROM charge_device WHERE device_code='DEMO_B-PILE-01'");
        station = id("SELECT station_id FROM charge_device WHERE id=?", local);
        long tenant = id("SELECT tenant_id FROM charge_device WHERE id=?", local);
        draft = id("SELECT id FROM charge_station WHERE tenant_id=? AND station_code='DRAFT'", tenant);
        foreignStation = id("SELECT station_id FROM charge_device WHERE id=?", foreign);
        operator = id("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "utilization_manager";
        credentials.password = "Utilization-Test-2026";
        managers.createManager(operator, station, credentials);
        manager = id("SELECT id FROM sys_admin WHERE username=?", credentials.username);

        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES('13900006543','test-only')");
        db.update("UPDATE charge_gun SET create_time='2024-02-28 00:00:00'");
        long added = addDevice(tenant, "UTIL-NEW");
        addDevice(tenant, "UTIL-NO-GUN");
        long firstGun = id("SELECT id FROM charge_gun WHERE device_id=?", local);
        long addedGun = addGun(added, "01", TODAY + " 06:00:00");
        addGun(added, "02", TODAY + " 18:00:00");
        long foreignGun = id("SELECT id FROM charge_gun WHERE device_id=?", foreign);

        long leap = midnight(LEAP), today = midnight(TODAY);
        order(firstGun, leap - HOUR, leap + 2 * HOUR, false);
        order(firstGun, leap + HOUR, leap + 3 * HOUR, false);
        order(firstGun, today - HOUR, today + 2 * HOUR, false);
        order(firstGun, today + 10 * HOUR, null, true);
        order(firstGun, today + 3 * HOUR, null, false);
        order(firstGun, today + 5 * HOUR, today + 4 * HOUR, false);
        order(firstGun, null, today + 9 * HOUR, false);
        order(firstGun, AS_OF, AS_OF + HOUR, false);
        order(addedGun, today + 5 * HOUR, today + 8 * HOUR, false);
        order(foreignGun, leap, today, false);
    }

    @Test
    void mergesSameGunOverlapAndSplitsBeijingDaysWithPartialCapacity() throws Exception {
        JsonNode report = payload(query(station, operator, "", LEAP, TOMORROW));
        assertEquals(AS_OF, report.path("asOfMs").asLong());
        assertEquals(3, report.path("days").size());
        assertEquals(LEAP, report.at("/days/0/day").textValue());
        assertUsage(report.at("/days/0"), 24, 4, "16.67");
        assertUsage(report.at("/days/1"), 18, 6, "33.33");
        assertUsage(report.at("/days/2"), 0, 0, null);
        assertUsage(report.path("total"), 42, 10, "23.81");
        assertEquals(3, report.path("devices").size());
        assertUsage(report.at("/devices/0"), 36, 8, "22.22");
        assertUsage(report.at("/devices/1"), 6, 2, "33.33");
        assertEquals(1, report.at("/devices/1/gunCount").asInt());
        assertUsage(report.at("/devices/2"), 0, 0, null);
        assertUsage(payload(query(foreignStation, outsider, "", LEAP, LEAP)).path("total"), 24, 24, "100.00");
    }

    @Test
    void distinguishesZeroUsageFromNoCapacityAndChecksDateLimit() throws Exception {
        JsonNode idle = payload(query(station, operator, "", "2024-02-28", "2024-02-28"));
        assertUsage(idle.path("total"), 24, 1, "4.17");
        assertUsage(payload(query(station, operator, "", "2024-02-29", "2024-02-29")).at("/devices/1"), 0, 0, null);
        JsonNode noDevices = payload(query(draft, operator, "", "2024-02-01", "2024-03-02"));
        assertEquals(31, noDevices.path("days").size());
        assertTrue(noDevices.path("devices").isEmpty());
        assertUsage(noDevices.path("total"), 0, 0, null);
        assertUsage(payload(query(station, operator, "", TODAY, TODAY)).at("/devices/2"), 0, 0, null);
        assertUsage(payload(query(foreignStation, outsider, "", TODAY, TODAY)).path("total"), 12, 0, "0.00");
        query(station, operator, "", TODAY, LEAP).andExpect(status().isBadRequest());
        query(station, operator, "/export", "2024-02-01", "2024-03-03").andExpect(status().isBadRequest());
    }

    @Test
    void protectsQueryAndExportWithSameStationAccess() throws Exception {
        for (String suffix : new String[] {"", "/export"}) {
            http.perform(get(path(station, suffix)).param("from", LEAP).param("to", TODAY)).andExpect(status().isUnauthorized());
            query(station, outsider, suffix, LEAP, TODAY).andExpect(status().isNotFound());
            query(foreignStation, operator, suffix, LEAP, TODAY).andExpect(status().isNotFound());
            query(draft, manager, suffix, LEAP, TODAY).andExpect(status().isNotFound());
            query(station, manager, suffix, LEAP, TODAY).andExpect(status().isOk());
        }
    }

    @Test
    void workbookHasMatchingTotalsDailyAndDeviceBreakdownAndAuditsExport() throws Exception {
        byte[] bytes = query(station, operator, "/export", LEAP, TOMORROW).andExpect(status().isOk())
                .andExpect(content().contentType(FinancialReportController.XLSX)).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            assertEquals(3, workbook.getNumberOfSheets());
            Row total = workbook.getSheet("站点汇总").getRow(5);
            assertEquals(42 * HOUR, total.getCell(0).getNumericCellValue(), 0.0);
            assertEquals(10 * HOUR, total.getCell(1).getNumericCellValue(), 0.0);
            assertEquals(0.2381, total.getCell(2).getNumericCellValue(), 0.000001);
            assertEquals("0.00%", total.getCell(2).getCellStyle().getDataFormatString());
            Sheet days = workbook.getSheet("每日利用率");
            assertEquals(LEAP, days.getRow(1).getCell(0).getStringCellValue());
            assertNull(days.getRow(3).getCell(3, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL));
            assertEquals("UTIL-NEW", workbook.getSheet("设备明细").getRow(2).getCell(1).getStringCellValue());
        }
        assertEquals(1, id("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND station_id=?"
                + " AND operation='STATION_UTILIZATION_EXPORT' AND reason=?", operator, station, LEAP + " ~ " + TOMORROW));
    }

    private long addDevice(long tenant, String code) {
        db.update("INSERT INTO charge_device(tenant_id,station_id,device_code,name) VALUES(?,?,?,?)", tenant, station, code, code);
        return id("SELECT id FROM charge_device WHERE device_code=?", code);
    }

    private long addGun(long device, String number, String registered) {
        String token = UUID.randomUUID().toString();
        db.update("INSERT INTO charge_gun(device_id,gun_no,connector_type,max_power_kw,qr_token,create_time) VALUES(?,?,'DC',60,?,?)",
                device, number, token, registered);
        return id("SELECT id FROM charge_gun WHERE qr_token=?", token);
    }

    private void order(long gun, Long started, Long ended, boolean active) {
        db.update("INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,active_gun_id,"
                        + "station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms,started_ms,ended_ms)"
                        + " SELECT ?,u.id,?,d.station_id,d.tenant_id,d.id,g.id,?,'测试站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,?,?,?,?"
                        + " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id JOIN charge_owner u ON u.phone='13900006543' WHERE g.id=?",
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), active ? gun : null,
                active ? "CHARGING" : "AWAITING_REVIEW", midnight(LEAP) - 2 * HOUR, started, ended, gun);
    }

    private static void assertUsage(JsonNode node, long capacityHours, long occupiedHours, String percent) {
        assertEquals(capacityHours * HOUR, node.path("capacityMs").asLong(-1));
        assertEquals(occupiedHours * HOUR, node.path("occupiedMs").asLong(-1));
        if (percent == null) assertTrue(node.path("utilizationPercent").isNull());
        else assertEquals(percent, node.path("utilizationPercent").textValue());
    }

    private long id(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }

    private static long midnight(String day) { return LocalDate.parse(day).atStartOfDay(SHANGHAI).toInstant().toEpochMilli(); }

    private static String path(long station, String suffix) { return "/api/v1/admin/stations/" + station + "/device-utilization" + suffix; }

    private ResultActions query(long station, long actor, String suffix, String from, String to) throws Exception {
        return http.perform(get(path(station, suffix)).param("from", from).param("to", to).header("Authorization", "Bearer " + tokens.issue(actor)));
    }

    private JsonNode payload(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data");
    }
}
