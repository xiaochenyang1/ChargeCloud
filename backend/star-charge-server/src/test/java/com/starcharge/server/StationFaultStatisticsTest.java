package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.starcharge.server.admin.OperatorController;
import com.starcharge.server.admin.StationManagementService;
import com.starcharge.server.security.AdminTokens;
import java.io.ByteArrayInputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import javax.sql.DataSource;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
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

@SpringBootTest(properties = {
    "spring.datasource.url=${STATION_FAULT_IT_DB_URL:jdbc:h2:mem:stationFaultStatistics;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${STATION_FAULT_IT_DB_USER:sa}",
    "spring.datasource.password=${STATION_FAULT_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StationFaultStatisticsTest {
    private static final String FIRST = "2024-02-29", SECOND = "2024-03-01", LAST = "2024-03-02", NEXT = "2024-03-03";
    private static final String ORDER = "11111111-0000-0000-0000-000000000001";
    private static final String SESSION = "11111111-0000-0000-0000-000000000004";
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    private long station, foreignStation, otherLocalStation, operator, manager, outsider;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        fixtures.setSqlScriptEncoding("UTF-8");
        for (String script : new String[] {"fixtures/demo.sql", "fixtures/demo_equipment.sql", "fixtures/demo_admin.sql", "finance_fixture.sql"}) {
            fixtures.addScript(new ClassPathResource(script));
        }
        fixtures.execute(source);
        long device = number("SELECT id FROM charge_device WHERE device_code='DEMO_A-PILE-01'");
        long foreignDevice = number("SELECT id FROM charge_device WHERE device_code='DEMO_B-PILE-01'");
        station = number("SELECT station_id FROM charge_device WHERE id=?", device);
        foreignStation = number("SELECT station_id FROM charge_device WHERE id=?", foreignDevice);
        otherLocalStation = number("SELECT id FROM charge_station WHERE station_code='DRAFT' AND tenant_id="
                + "(SELECT tenant_id FROM charge_device WHERE id=?)", device);
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "fault_statistics_manager";
        credentials.password = "Fault-Statistics-2026";
        managers.createManager(operator, station, credentials);
        manager = number("SELECT id FROM sys_admin WHERE username=?", credentials.username);

        long old = ms(FIRST) - 1;
        long recovered = hardwareAlarm(device, "OFFLINE", "", "CLOSED", old, ms(FIRST));
        ticket(recovered, "ACCEPTED", ms(SECOND), "ACCEPT");
        long closed = hardwareAlarm(device, "OFFLINE", "", "CLOSED", ms(FIRST) + 1, null);
        db.update("INSERT INTO device_alarm_record(alarm_id,admin_id,action,note,recorded_ms) VALUES(?,?,'CLOSE','人工关闭',?)",
                closed, operator, ms(SECOND));
        ticket(closed, "AWAITING_ACCEPTANCE", ms(SECOND), "SUBMIT");
        long gun = hardwareAlarm(device, "GUN_FAULT", "01", "OPEN", ms(SECOND), ms(NEXT));
        ticket(gun, "ACCEPTED", ms(NEXT), "ACCEPT");
        hardwareAlarm(device, "GUN_FAULT", "02", "OPEN", ms(NEXT), null);
        hardwareAlarm(foreignDevice, "GUN_FAULT", "01", "OPEN", ms(FIRST), ms(SECOND));
        db.update("INSERT INTO device_alarm(device_id,gun_no,kind,source,opened_ms,recovered_ms,active_slot,order_no,session_id,command_key,verification)"
                        + " VALUES(?,'01','START_TIMEOUT','COMMAND_TIMEOUT',?,?,NULL,?,?,?,'STARTED')",
                device, old, ms(SECOND), ORDER, SESSION, ORDER);
    }

    @Test
    void countsSeparateEventsAndFillsEmptyDatesAndTypes() throws Exception {
        query(station, manager, "", FIRST, LAST).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.total.openedAlarms").value(2))
                .andExpect(jsonPath("$.data.total.recoveredAlarms").value(1))
                .andExpect(jsonPath("$.data.total.verifiedTimeouts").value(1))
                .andExpect(jsonPath("$.data.total.acceptedTickets").value(1))
                .andExpect(jsonPath("$.data.days.length()").value(3))
                .andExpect(jsonPath("$.data.days[0].day").value(FIRST))
                .andExpect(jsonPath("$.data.days[0].openedAlarms").value(1))
                .andExpect(jsonPath("$.data.days[0].recoveredAlarms").value(1))
                .andExpect(jsonPath("$.data.days[1].verifiedTimeouts").value(1))
                .andExpect(jsonPath("$.data.days[1].acceptedTickets").value(1))
                .andExpect(jsonPath("$.data.days[2].openedAlarms").value(0))
                .andExpect(jsonPath("$.data.kinds.length()").value(6))
                .andExpect(jsonPath("$.data.kinds[0].kind").value("OFFLINE"))
                .andExpect(jsonPath("$.data.kinds[0].acceptedTickets").value(1))
                .andExpect(jsonPath("$.data.kinds[2].kind").value("START_TIMEOUT"))
                .andExpect(jsonPath("$.data.kinds[2].recoveredAlarms").value(0))
                .andExpect(jsonPath("$.data.kinds[2].verifiedTimeouts").value(1));
        query(station, operator, "", NEXT, NEXT).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days.length()").value(1))
                .andExpect(jsonPath("$.data.total.openedAlarms").value(1))
                .andExpect(jsonPath("$.data.total.recoveredAlarms").value(1))
                .andExpect(jsonPath("$.data.total.acceptedTickets").value(1));
    }

    @Test
    void checksAccessAndDateRangeForQueryAndExport() throws Exception {
        http.perform(get(path(station, "")).param("from", FIRST).param("to", LAST)).andExpect(status().isUnauthorized());
        for (String suffix : new String[] {"", "/export"}) {
            query(station, outsider, suffix, FIRST, LAST).andExpect(status().isNotFound());
            query(foreignStation, operator, suffix, FIRST, LAST).andExpect(status().isNotFound());
            query(otherLocalStation, manager, suffix, FIRST, LAST).andExpect(status().isNotFound());
            query(station, operator, suffix, LAST, FIRST).andExpect(status().isBadRequest());
            query(station, operator, suffix, FIRST, "2024-03-31").andExpect(status().isBadRequest());
        }
        query(station, operator, "", FIRST, "2024-03-30").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.days.length()").value(31));
    }

    @Test
    void exportsSameMetricsAndRecordsAnAudit() throws Exception {
        byte[] bytes = query(station, manager, "/export", FIRST, LAST).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"station-fault-statistics-" + station + "-" + FIRST + "-" + LAST + ".xlsx\""))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            assertEquals(3, workbook.getNumberOfSheets());
            assertEquals(2, workbook.getSheet("故障汇总").getRow(4).getCell(1).getNumericCellValue());
            assertEquals("设备离线", workbook.getSheet("按类型汇总").getRow(1).getCell(0).getStringCellValue());
            assertEquals(1, workbook.getSheet("每日明细").getRow(2).getCell(3).getNumericCellValue());
            assertEquals(1, workbook.getSheet("每日明细").getRow(2).getCell(4).getNumericCellValue());
        }
        assertEquals(1, number("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND station_id=? AND operation=? AND reason=?",
                manager, station, "STATION_FAULT_STATISTICS_EXPORT", FIRST + " ~ " + LAST));
    }

    private long hardwareAlarm(long device, String kind, String gun, String state, long opened, Long recovered) {
        db.update("INSERT INTO device_alarm(device_id,kind,gun_no,source,state,opened_ms,recovered_ms,active_slot) VALUES(?,?,?,'DEVICE_REPORT',?,?,?,?)",
                device, kind, gun, state, opened, recovered, recovered == null ? 1 : null);
        return number("SELECT id FROM device_alarm WHERE device_id=? AND kind=? AND gun_no=? AND opened_ms=?", device, kind, gun, opened);
    }

    private void ticket(long alarm, String state, long event, String action) {
        db.update("INSERT INTO station_fault_ticket(station_id,alarm_id,assignee_id,state,revision,created_ms,updated_ms) VALUES(?,?,?,?,3,?,?)",
                station, alarm, operator, state, event - 1, event);
        db.update("INSERT INTO station_fault_ticket_record(ticket_id,revision,actor_id,action,note,recorded_ms)"
                        + " SELECT id,3,?,?,'测试',? FROM station_fault_ticket WHERE alarm_id=?", operator, action, event, alarm);
    }

    private ResultActions query(long stationId, long actor, String suffix, String from, String to) throws Exception {
        return http.perform(get(path(stationId, suffix)).param("from", from).param("to", to)
                .header("Authorization", "Bearer " + tokens.issue(actor)));
    }

    private static String path(long station, String suffix) { return "/api/v1/admin/stations/" + station + "/fault-statistics" + suffix; }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
    private static long ms(String day) { return LocalDate.parse(day).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(); }
}
