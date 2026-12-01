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
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = {
    "spring.datasource.url=${MEMBER_CONVERSION_IT_DB_URL:jdbc:h2:mem:memberConversion;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${MEMBER_CONVERSION_IT_DB_USER:sa}",
    "spring.datasource.password=${MEMBER_CONVERSION_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorMemberConversionTest {
    private static final String FIRST = "2024-02-29", SECOND = "2024-03-01", EMPTY = "2024-03-02", AFTER = "2024-03-03";
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;
    @Autowired DataSource source;
    @Autowired StationManagementService managers;
    private long tenant, otherTenant, admin, outsider, manager;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_equipment.sql"), new ClassPathResource("fixtures/demo_admin.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        tenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        otherTenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        admin = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        long device = number("SELECT id FROM charge_device WHERE device_code='DEMO_A-PILE-01'");
        long station = number("SELECT station_id FROM charge_device WHERE id=?", device);
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "conversion_manager";
        credentials.password = "Conversion-Fixture-2026";
        managers.createManager(admin, station, credentials);
        manager = number("SELECT id FROM sys_admin WHERE username=?", credentials.username);

        long first = ms(FIRST), second = ms(SECOND), after = ms(AFTER);
        long converted = owner("13900006601"), previous = owner("13900006602"), late = owner("13900006603");
        long direct = owner("13900006604"), pending = owner("13900006605"), simultaneous = owner("13900006606");
        long plan = plan(tenant), foreignPlan = plan(otherTenant);
        charge(device, converted, first);
        charge(device, converted, second + 1000);
        charge(device, previous, first + 2000);
        charge(device, late, first + 3000);
        charge(device, pending, second);
        charge(device, simultaneous, first + 4000);
        purchase(otherTenant, foreignPlan, converted, first - 10000, "PAID");
        purchase(tenant, plan, converted, second, "PAID");
        purchase(tenant, plan, converted, second, "PAID");
        purchase(tenant, plan, previous, first - 90000000, "PAID");
        purchase(tenant, plan, previous, first, "PAID");
        purchase(tenant, plan, late, after, "PAID");
        purchase(tenant, plan, direct, first, "PAID");
        purchase(tenant, plan, pending, second + 500, "PENDING");
        purchase(tenant, plan, pending, second + 600, "CLOSED");
        purchase(tenant, plan, simultaneous, first + 4000, "PAID");
    }

    @Test
    void groupsFirstPaymentsAndRenewalsSeparatelyFromDeduplicatedChargingCohorts() throws Exception {
        JsonNode report = payload(query(tenant, admin, "", FIRST, EMPTY));
        assertEquals(Long.toString(tenant), report.path("tenantId").asText());
        assertEquals(3, report.path("days").size());
        assertFigures(report.path("total"), 3, 2, 4, 2, "50.00");
        assertEquals(FIRST, report.at("/days/0/day").asText());
        assertFigures(report.at("/days/0"), 2, 1, 3, 2, "66.67");
        assertFigures(report.at("/days/1"), 1, 1, 1, 0, "0.00");
        assertFigures(report.at("/days/2"), 0, 0, 0, 0, null);
        assertFigures(payload(query(tenant, admin, "", FIRST, FIRST)).path("total"), 2, 1, 3, 1, "33.33");
        assertFigures(payload(query(tenant, admin, "", AFTER, AFTER)).path("total"), 1, 0, 0, 0, null);
        assertFigures(payload(query(otherTenant, outsider, "", FIRST, EMPTY)).path("total"), 0, 0, 0, 0, null);
    }

    @Test
    void queryAndExportRequireTenantGrantAndRejectInvalidDates() throws Exception {
        for (String suffix : new String[] {"", "/export"}) {
            http.perform(get(path(tenant, suffix)).param("from", FIRST).param("to", EMPTY)).andExpect(status().isUnauthorized());
            query(tenant, outsider, suffix, FIRST, EMPTY).andExpect(status().isNotFound());
            query(otherTenant, admin, suffix, FIRST, EMPTY).andExpect(status().isNotFound());
            query(tenant, manager, suffix, FIRST, EMPTY).andExpect(status().isNotFound());
            query(tenant, admin, suffix, EMPTY, FIRST).andExpect(status().isBadRequest());
            query(tenant, admin, suffix, "2024-02-30", EMPTY).andExpect(status().isBadRequest());
            query(tenant, admin, suffix, FIRST, "2024-03-31").andExpect(status().isBadRequest());
        }
        assertEquals(31, payload(query(tenant, admin, "", FIRST, "2024-03-30")).path("days").size());
    }

    @Test
    void workbookKeepsRoundedRateAndAbsenceOfDenominatorAndAuditsExport() throws Exception {
        byte[] bytes = query(tenant, admin, "/export", FIRST, EMPTY).andExpect(status().isOk())
                .andExpect(content().contentType(FinancialReportController.XLSX)).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet summary = workbook.getSheet("转化汇总"), days = workbook.getSheet("每日明细");
            assertEquals(3, days.getLastRowNum());
            assertEquals(FIRST, days.getRow(1).getCell(0).getStringCellValue());
            assertEquals(0.6667, days.getRow(1).getCell(5).getNumericCellValue(), 0.000001);
            assertEquals(0.0, days.getRow(2).getCell(5).getNumericCellValue(), 0.000001);
            assertNull(days.getRow(3).getCell(5, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL));
            assertEquals(0.50, summary.getRow(4).getCell(5).getNumericCellValue(), 0.000001);
            assertEquals("0.00%", summary.getRow(4).getCell(5).getCellStyle().getDataFormatString());
        }
        assertEquals(1L, number("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND tenant_id=? AND station_id IS NULL"
                + " AND operation='OPERATOR_MEMBER_CONVERSION_EXPORT' AND reason=?", admin, tenant, FIRST + " ~ " + EMPTY));
    }

    private long plan(long tenantId) {
        String request = UUID.randomUUID().toString();
        db.update("INSERT INTO member_plan(tenant_id,request_id,name,price,duration_days,benefits) VALUES(?,?,'测试套餐',9,1,'会员')", tenantId, request);
        return number("SELECT id FROM member_plan WHERE request_id=?", request);
    }

    private void purchase(long tenantId, long plan, long owner, long time, String state) {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        boolean paid = "PAID".equals(state);
        db.update("INSERT INTO member_purchase(purchase_no,owner_id,tenant_id,plan_id,plan_revision,request_id,plan_name,price,duration_days,"
                + "benefits,state,created_ms,trade_no,recorded_ms,starts_ms,ends_ms) VALUES(?,?,?,?,1,?,'测试套餐',9,1,'会员',?,?,?,?,?,?)",
                "M" + suffix, owner, tenantId, plan, UUID.randomUUID().toString(), state, time - 500,
                paid ? suffix : null, paid ? time : null, paid ? time : null, paid ? time + 86400000L : null);
    }

    private void charge(long device, long owner, long time) {
        String order = UUID.randomUUID().toString(), payment = UUID.randomUUID().toString().replace("-", "");
        db.update("INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,station_name,"
                + "device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms,ended_ms)"
                + " SELECT ?,?,?,d.station_id,d.tenant_id,d.id,g.id,'测试站',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,'COMPLETED',?,?"
                + " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id WHERE d.id=? AND g.gun_no='01'",
                order, owner, UUID.randomUUID().toString(), time - 2000, time - 1000, device);
        db.update("INSERT INTO charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)"
                + " VALUES(?,?,?,6,6,0,0,0,6)", order, UUID.randomUUID().toString(), time - 100);
        db.update("INSERT INTO payment_order(payment_no,order_no,tenant_id,app_id,seller_id,amount,state,created_ms,expires_ms,next_check_ms)"
                + " SELECT ?,order_no,tenant_id,'app','seller',6,'PAID',?,?,0 FROM charge_order WHERE order_no=?", payment, time - 50, time, order);
        db.update("INSERT INTO payment_record(payment_no,tenant_id,order_no,trade_no,amount,recorded_ms)"
                + " SELECT payment_no,tenant_id,order_no,?,amount,? FROM payment_order WHERE payment_no=?", payment, time, payment);
    }

    private long owner(String phone) {
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES(?,'fixture')", phone);
        return number("SELECT id FROM charge_owner WHERE phone=?", phone);
    }

    private static void assertFigures(JsonNode figures, int first, int renewal, int eligible, int converted, String percent) {
        assertEquals(first, figures.path("firstPaidMembers").asInt(-1));
        assertEquals(renewal, figures.path("renewalOrders").asInt(-1));
        assertEquals(eligible, figures.path("eligibleChargingOwners").asInt(-1));
        assertEquals(converted, figures.path("convertedChargingOwners").asInt(-1));
        if (percent == null) assertTrue(figures.path("conversionPercent").isNull());
        else assertEquals(percent, figures.path("conversionPercent").textValue());
    }

    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
    private static long ms(String day) { return LocalDate.parse(day).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(); }
    private static String path(long tenantId, String suffix) { return "/api/v1/admin/operators/" + tenantId + "/member-conversion" + suffix; }
    private ResultActions query(long tenantId, long actor, String suffix, String from, String to) throws Exception {
        return http.perform(get(path(tenantId, suffix)).param("from", from).param("to", to).header("Authorization", "Bearer " + tokens.issue(actor)));
    }
    private JsonNode payload(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data");
    }
}
