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
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.poi.ss.usermodel.Sheet;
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
    "spring.datasource.url=${STATION_OPS_IT_DB_URL:jdbc:h2:mem:stationOperations;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${STATION_OPS_IT_DB_USER:sa}",
    "spring.datasource.password=${STATION_OPS_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StationOperationsTest {
    private static final String FIRST = "2024-02-28", LEAP = "2024-02-29", LAST = "2024-03-01", NEXT = "2024-03-02";
    private static final String PAID_ORDER = "11111111-0000-0000-0000-000000000001";
    private static final String LARGE_DAY = "2024-04-01", LARGE_AMOUNT = "1543210987654321.23";
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    @Autowired DataSource source;
    private long station, outsiderStation, operator, outsider, manager;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        fixtures.setSqlScriptEncoding("UTF-8");
        for (String script : new String[] {"fixtures/demo.sql", "fixtures/demo_equipment.sql", "fixtures/demo_admin.sql", "finance_fixture.sql"})
            fixtures.addScript(new ClassPathResource(script));
        fixtures.execute(source);
        long localDevice = id("SELECT id FROM charge_device WHERE device_code='DEMO_A-PILE-01'");
        long foreignDevice = id("SELECT id FROM charge_device WHERE device_code='DEMO_B-PILE-01'");
        station = id("SELECT station_id FROM charge_device WHERE id=?", localDevice);
        outsiderStation = id("SELECT station_id FROM charge_device WHERE id=?", foreignDevice);
        operator = id("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "operations_manager";
        credentials.password = "Operation-Test-2026";
        managers.createManager(operator, station, credentials);
        manager = id("SELECT id FROM sys_admin WHERE username=?", credentials.username);

        db.update("UPDATE charge_order SET created_ms=?,ended_ms=? WHERE order_no=?", ms(FIRST) - 1, ms(LEAP), PAID_ORDER);
        db.update("UPDATE charge_bill SET created_ms=? WHERE order_no=?", ms(NEXT), PAID_ORDER);
        db.update("UPDATE payment_record SET recorded_ms=?,channel_ms=? WHERE order_no=?", ms(LAST), ms(LEAP), PAID_ORDER);
        db.update("UPDATE refund_record SET recorded_ms=?,channel_ms=? WHERE refund_no=?",
                ms(LEAP) - 1, ms(LEAP), "22222222222222222222222222222222");
        db.update("UPDATE refund_record SET recorded_ms=? WHERE refund_no=?", ms(LAST) + 1, "33333333333333333333333333333333");
        order(localDevice, "AWAITING_REVIEW", ms(FIRST), ms(LAST));
        String free = order(localDevice, "COMPLETED", ms(LEAP), ms(LAST) - 1);
        bill(free, ms(NEXT), "1.234", "0.00");
        order(localDevice, "CANCELLED", ms(NEXT), null);
        String foreign = order(foreignDevice, "COMPLETED", ms(FIRST), ms(LEAP));
        bill(foreign, ms(LEAP), "99.123", "50.00");
        payment(foreign, ms(LAST), "50.00");
        String large = order(localDevice, "COMPLETED", ms(LARGE_DAY), ms(LARGE_DAY) + 50);
        bill(large, ms(LARGE_DAY) + 100, "9.876", LARGE_AMOUNT);
        payment(large, ms(LARGE_DAY) + 100, LARGE_AMOUNT);
        db.update("INSERT INTO device_alarm(device_id,kind,gun_no,source,state,opened_ms,recovered_ms,active_slot)"
                        + " VALUES(?,'GUN_FAULT','01','DEVICE_REPORT','CLOSED',?,?,NULL),"
                        + " (?,'OFFLINE','','HEARTBEAT_TIMEOUT','OPEN',?,NULL,1),"
                        + " (?,'GUN_FAULT','01','DEVICE_REPORT','OPEN',?,NULL,1),"
                        + " (?,'OFFLINE','','HEARTBEAT_TIMEOUT','OPEN',?,NULL,1)",
                localDevice, ms(FIRST), ms(LEAP), localDevice, ms(LAST), localDevice, ms(NEXT), foreignDevice, ms(FIRST));
    }

    @Test
    void groupsEachMetricByItsOwnBeijingDayWithoutMultiplyingJoins() throws Exception {
        JsonNode data = payload(query(station, operator, "", FIRST, LAST));
        assertEquals(Long.toString(station), data.path("stationId").asText());
        assertEquals(3, data.path("days").size());
        assertFigures(data.at("/days/0"), FIRST, 1, 0, "0.000", "0.00", "2.00", "-2.00", 1, 1);
        assertFigures(data.at("/days/1"), LEAP, 1, 2, "7.749", "0.00", "0.00", "0.00", 0, 0);
        assertFigures(data.at("/days/2"), LAST, 0, 0, "0.000", "5.46", "3.46", "2.00", 1, 0);
        assertFigures(data.path("total"), null, 2, 2, "7.749", "5.46", "5.46", "0.00", 2, 1);
        assertEquals(data.at("/days/1"), payload(query(station, operator, "", LEAP, LEAP)).at("/days/0"));
    }

    @Test
    void validatesDateRangeAndFillsEveryEmptyDay() throws Exception {
        JsonNode zero = payload(query(station, operator, "", "2024-05-01", "2024-05-31"));
        assertEquals(31, zero.path("days").size());
        assertFigures(zero.at("/days/30"), "2024-05-31", 0, 0, "0.000", "0.00", "0.00", "0.00", 0, 0);
        query(station, operator, "", LAST, LEAP).andExpect(status().isBadRequest());
        query(station, operator, "", "2024-02-30", LAST).andExpect(status().isBadRequest());
        query(station, operator, "", "2024-05-01", "2024-06-01").andExpect(status().isBadRequest());
        query(station, operator, "/export", "2024-05-01", "2024-06-01").andExpect(status().isBadRequest());
    }

    @Test
    void queryAndExportKeepIdenticalStationGrants() throws Exception {
        long otherLocal = id("SELECT id FROM charge_station WHERE tenant_id=(SELECT tenant_id FROM charge_station WHERE id=?)"
                + " AND station_code='DRAFT'", station);
        for (String suffix : new String[] {"", "/export"}) {
            http.perform(get(path(station, suffix)).param("from", FIRST).param("to", LAST)).andExpect(status().isUnauthorized());
            query(station, outsider, suffix, FIRST, LAST).andExpect(status().isNotFound());
            query(outsiderStation, operator, suffix, FIRST, LAST).andExpect(status().isNotFound());
            query(otherLocal, manager, suffix, FIRST, LAST).andExpect(status().isNotFound());
            query(station, manager, suffix, FIRST, LAST).andExpect(status().isOk());
        }
        JsonNode foreign = payload(query(outsiderStation, outsider, "", FIRST, LAST));
        assertFigures(foreign.path("total"), null, 1, 1, "99.123", "50.00", "0.00", "50.00", 1, 0);
    }

    @Test
    void workbookMatchesApiAndKeepsDecimalsBeyondExcelNumericPrecision() throws Exception {
        JsonNode data = payload(query(station, operator, "", LARGE_DAY, LARGE_DAY));
        assertEquals(LARGE_AMOUNT, data.at("/total/netAmount").textValue());
        byte[] bytes = query(station, operator, "/export", LARGE_DAY, LARGE_DAY).andExpect(status().isOk())
                .andExpect(content().contentType(FinancialReportController.XLSX)).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet days = workbook.getSheet("每日明细"), summary = workbook.getSheet("运营汇总");
            assertEquals(1, days.getLastRowNum());
            assertEquals(LARGE_DAY, days.getRow(1).getCell(0).getStringCellValue());
            assertEquals(9.876, days.getRow(1).getCell(3).getNumericCellValue(), 0.0000001);
            assertEquals("#,##0.000", days.getRow(1).getCell(3).getCellStyle().getDataFormatString());
            assertEquals(LARGE_AMOUNT, days.getRow(1).getCell(4).getStringCellValue());
            assertEquals(LARGE_AMOUNT, summary.getRow(4).getCell(6).getStringCellValue());
        }
        assertEquals(1L, id("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND station_id=?"
                + " AND operation='STATION_OPERATIONS_EXPORT' AND reason=?", operator, station, LARGE_DAY + " ~ " + LARGE_DAY));
    }

    private static void assertFigures(JsonNode item, String day, int created, int billed, String energy,
            String paid, String refunded, String net, int alarms, int faults) {
        if (day != null) assertEquals(day, item.path("day").asText());
        assertEquals(created, item.path("createdOrders").asInt(-1));
        assertEquals(billed, item.path("billedOrders").asInt(-1));
        assertEquals(energy, item.path("energyKwh").textValue());
        assertEquals(paid, item.path("paidAmount").textValue());
        assertEquals(refunded, item.path("refundedAmount").textValue());
        assertEquals(net, item.path("netAmount").textValue());
        assertEquals(alarms, item.path("alarms").asInt(-1));
        assertEquals(faults, item.path("faultAlarms").asInt(-1));
    }

    private String order(long device, String state, long created, Long ended) {
        String number = UUID.randomUUID().toString();
        db.update("INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,"
                        + "device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms,ended_ms)"
                        + " SELECT ?,u.id,?,d.station_id,d.tenant_id,d.id,g.id,'测试站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,?,?,?"
                        + " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id"
                        + " JOIN charge_owner u ON u.phone='13900006543' WHERE d.id=?",
                number, UUID.randomUUID().toString(), state, created, ended, device);
        return number;
    }

    private void bill(String order, long created, String energy, String payable) {
        db.update("INSERT INTO charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)"
                        + " VALUES(?,?,?,?,?,0,0,0,?)", order, UUID.randomUUID().toString(), created,
                new BigDecimal(energy), new BigDecimal(payable), new BigDecimal(payable));
    }

    private void payment(String order, long recorded, String paid) {
        String payment = UUID.randomUUID().toString().replace("-", "");
        db.update("INSERT INTO payment_order(payment_no,order_no,tenant_id,app_id,seller_id,amount,state,created_ms,expires_ms,next_check_ms)"
                        + " SELECT ?,order_no,tenant_id,'app','seller',?,'PAID',?,?,0 FROM charge_order WHERE order_no=?",
                payment, new BigDecimal(paid), recorded, recorded, order);
        db.update("INSERT INTO payment_record(payment_no,tenant_id,order_no,trade_no,amount,recorded_ms)"
                        + " SELECT payment_no,tenant_id,order_no,?,amount,? FROM payment_order WHERE payment_no=?",
                payment, recorded, payment);
    }

    private long id(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }

    private static long ms(String day) {
        return LocalDate.parse(day).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
    }

    private static String path(long station, String suffix) { return "/api/v1/admin/stations/" + station + "/operations" + suffix; }

    private ResultActions query(long station, long actor, String suffix, String from, String to) throws Exception {
        return http.perform(get(path(station, suffix)).param("from", from).param("to", to)
                .header("Authorization", "Bearer " + tokens.issue(actor)));
    }

    private JsonNode payload(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data");
    }
}
