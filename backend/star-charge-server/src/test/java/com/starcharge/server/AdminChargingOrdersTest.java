package com.starcharge.server;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.OperatorController;
import com.starcharge.server.admin.StationManagementService;
import com.starcharge.server.security.AdminTokens;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.apache.poi.ss.usermodel.CellType;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties = {
    "spring.datasource.url=${ORDERS_IT_DB_URL:jdbc:h2:mem:adminChargingOrders;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${ORDERS_IT_DB_USER:sa}",
    "spring.datasource.password=${ORDERS_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AdminChargingOrdersTest {
    private static final String PATH = "/api/v1/admin/orders";
    private static final String DAY = "2026-02-02", NEXT = "2026-02-03", LIMIT_DAY = "2026-02-04";
    private static final String ORDER_INSERT = "INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,"
            + "station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)"
            + " SELECT ?,?,?,d.station_id,d.tenant_id,d.id,g.id,'=站点快照',d.device_code,g.gun_no,g.qr_token,1,'FLAT',1,0,?,?"
            + " FROM charge_gun g JOIN charge_device d ON d.id=g.device_id WHERE d.id=? AND g.gun_no='01'";

    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    private long operator, outsider, manager, noScope, station, secondStation, outsideStation, device, owner, anotherOwner;
    private String paid, free, unpaid, pending, unbilled, foreign;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator();
        fixtures.setSqlScriptEncoding("UTF-8");
        for (String script : Arrays.asList("demo.sql", "demo_equipment.sql", "demo_admin.sql"))
            fixtures.addScript(new ClassPathResource("fixtures/" + script));
        fixtures.execute(source);
        device = id("SELECT id FROM charge_device WHERE device_code='DEMO_A-PILE-01'");
        long outsideDevice = id("SELECT id FROM charge_device WHERE device_code='DEMO_B-PILE-01'");
        station = id("SELECT station_id FROM charge_device WHERE id=?", device);
        outsideStation = id("SELECT station_id FROM charge_device WHERE id=?", outsideDevice);
        secondStation = id("SELECT candidate.id FROM charge_station candidate JOIN charge_station test ON test.tenant_id=candidate.tenant_id"
                + " WHERE test.id=? AND candidate.station_code='DRAFT'", station);
        db.update("INSERT INTO charge_device(tenant_id,station_id,device_code,name) SELECT tenant_id,id,'ORDERS-SECOND','测试桩' FROM charge_station WHERE id=?", secondStation);
        long secondDevice = id("SELECT id FROM charge_device WHERE device_code='ORDERS-SECOND'");
        db.update("INSERT INTO charge_gun(device_id,gun_no,connector_type,max_power_kw,qr_token) VALUES(?,'01','DC',60,?)", secondDevice, uuid());
        db.update("INSERT INTO charge_owner(phone,password_hash) VALUES('13900005490','fixture'),('13900005491','fixture')");
        owner = id("SELECT id FROM charge_owner WHERE phone='13900005490'");
        anotherOwner = id("SELECT id FROM charge_owner WHERE phone='13900005491'");
        operator = id("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        outsider = id("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        db.update("INSERT INTO sys_admin(username,password_hash) VALUES('orders_no_scope','fixture')");
        noScope = id("SELECT id FROM sys_admin WHERE username='orders_no_scope'");
        OperatorController.Credentials credentials = new OperatorController.Credentials();
        credentials.username = "orders_station_manager";
        credentials.password = "Orders-Test-2026";
        managers.createManager(operator, station, credentials);
        manager = id("SELECT id FROM sys_admin WHERE username=?", credentials.username);

        long midnight = ms(DAY);
        order(device, owner, "CANCELLED", midnight - 1);
        paid = order(device, owner, "COMPLETED", midnight);
        bill(paid, "1234567890123456.71");
        payment(paid, "1234567890123456.71", "PAID");
        free = order(secondDevice, anotherOwner, "COMPLETED", midnight);
        bill(free, "0.00");
        unpaid = order(device, anotherOwner, "PENDING_PAYMENT", midnight);
        bill(unpaid, "6.20");
        payment(unpaid, "6.20", "CLOSED");
        pending = order(secondDevice, owner, "PENDING_PAYMENT", midnight);
        bill(pending, "8.30");
        payment(pending, "8.30", "PENDING");
        unbilled = order(device, owner, "CHARGING", ms(NEXT) - 1);
        order(device, owner, "VERIFYING", ms(NEXT));
        foreign = order(outsideDevice, owner, "COMPLETED", midnight);
        bill(foreign, "99.00");
    }

    @Test
    void filtersBeijingDatesAndPaginatesSameMillisecondWithoutRepeats() throws Exception {
        List<String> ordered = new ArrayList<>();
        String cursor = null;
        do {
            MockHttpServletRequestBuilder request = query(operator, "", DAY).param("size", "2");
            if (cursor != null) request.param("beforeId", cursor);
            JsonNode page = data(request);
            ordered.addAll(orderNumbers(page));
            cursor = page.path("nextBeforeId").asText(null);
        } while (cursor != null);
        assertEquals(Arrays.asList(unbilled, pending, unpaid, free, paid), ordered);
        for (String[] match : new String[][] {{"PAID", paid}, {"FREE", free}, {"UNPAID", unpaid}, {"PENDING", pending}, {"UNBILLED", unbilled}})
            assertEquals(Arrays.asList(match[1]), orderNumbers(data(query(operator, "", DAY).param("paymentState", match[0]))));
        assertEquals(Arrays.asList(pending), orderNumbers(data(query(operator, "", DAY).param("state", "PENDING_PAYMENT")
                .param("ownerId", Long.toString(owner)).param("stationId", Long.toString(secondStation)))));
        assertEquals(Arrays.asList(paid), orderNumbers(data(query(operator, "", DAY).param("orderNo", paid))));
    }

    @Test
    void listsAndDownloadsOnlyCurrentGrantsAndCannotOpenForeignDetails() throws Exception {
        http.perform(get(PATH)).andExpect(status().isUnauthorized());
        assertEquals(Arrays.asList(unbilled, unpaid, paid), orderNumbers(data(query(manager, "", DAY))));
        assertEquals(Arrays.asList(foreign), orderNumbers(data(query(outsider, "", DAY))));
        assertTrue(orderNumbers(data(query(noScope, "", DAY))).isEmpty());
        for (String suffix : Arrays.asList("", "/export")) {
            http.perform(query(operator, suffix, DAY).param("stationId", Long.toString(outsideStation))).andExpect(status().isNotFound());
            http.perform(query(manager, suffix, DAY).param("stationId", Long.toString(secondStation))).andExpect(status().isNotFound());
        }
        http.perform(auth(operator, "/" + foreign)).andExpect(status().isNotFound());
        http.perform(auth(manager, "/" + pending)).andExpect(status().isNotFound());
        http.perform(auth(noScope, "/" + paid)).andExpect(status().isNotFound());
        JsonNode detail = data(auth(manager, "/" + paid));
        assertEquals("1234567890123456.71", detail.path("paidAmount").textValue());
        assertEquals(Long.toString(owner), detail.path("ownerId").textValue());
        for (String field : Arrays.asList("qrToken", "phone", "tradeNo", "paymentNo")) assertFalse(detail.has(field));
        try (Workbook workbook = workbook(query(manager, "/export", DAY))) {
            assertEquals(Arrays.asList(unbilled, unpaid, paid), sheetNumbers(workbook.getSheetAt(0)));
        }
    }

    @Test
    void exportUsesSameFiltersAndPreservesMoneyAndText() throws Exception {
        MockHttpServletRequestBuilder request = query(operator, "/export", DAY).param("state", "COMPLETED");
        try (Workbook workbook = workbook(request)) {
            Sheet orders = workbook.getSheetAt(0);
            List<String> expected = orderNumbers(data(query(operator, "", DAY).param("state", "COMPLETED")));
            assertEquals(expected, sheetNumbers(orders));
            assertEquals(CellType.STRING, orders.getRow(2).getCell(2).getCellType());
            assertEquals("=站点快照", orders.getRow(2).getCell(2).getStringCellValue());
            assertEquals("2026-02-02 00:00:00.000", orders.getRow(2).getCell(8).getStringCellValue());
            assertEquals("1234567890123456.71", orders.getRow(2).getCell(14).getStringCellValue());
        }
        try (Workbook workbook = workbook(query(noScope, "/export", DAY))) {
            assertEquals("订单号", workbook.getSheetAt(0).getRow(0).getCell(0).getStringCellValue());
            assertTrue(sheetNumbers(workbook.getSheetAt(0)).isEmpty());
        }
    }

    @Test
    void rejectsInvalidFiltersAndOversizedExportsWithoutTruncating() throws Exception {
        http.perform(auth(operator, "").param("from", DAY).param("to", "2026-03-05")).andExpect(status().isBadRequest());
        http.perform(query(operator, "", DAY).param("beforeId", "0")).andExpect(status().isBadRequest());
        http.perform(query(operator, "", DAY).param("state", "INVALID")).andExpect(status().isBadRequest());
        http.perform(query(operator, "", DAY).param("ownerId", "-1")).andExpect(status().isBadRequest());
        http.perform(query(operator, "", DAY).param("orderNo", "123")).andExpect(status().isBadRequest());
        List<Object[]> records = new ArrayList<>();
        for (int index = 0; index < 2001; index++) records.add(new Object[] {uuid(), owner, uuid(), "CANCELLED", ms(LIMIT_DAY), device});
        db.batchUpdate(ORDER_INSERT, records);
        http.perform(query(operator, "/export", LIMIT_DAY)).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("ORDER_EXPORT_LIMIT"));
        http.perform(query(operator, "", LIMIT_DAY)).andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(30));
    }

    private MockHttpServletRequestBuilder auth(long actor, String suffix) {
        return get(PATH + suffix).header("Authorization", "Bearer " + tokens.issue(actor));
    }

    private MockHttpServletRequestBuilder query(long actor, String suffix, String date) {
        return auth(actor, suffix).param("from", date).param("to", date);
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(http.perform(request).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    private Workbook workbook(MockHttpServletRequestBuilder request) throws Exception {
        byte[] body = http.perform(request).andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andReturn().getResponse().getContentAsByteArray();
        return WorkbookFactory.create(new ByteArrayInputStream(body));
    }

    private static List<String> orderNumbers(JsonNode page) {
        List<String> result = new ArrayList<>();
        page.path("items").forEach(row -> result.add(row.path("orderNo").asText()));
        return result;
    }

    private static List<String> sheetNumbers(Sheet sheet) {
        List<String> result = new ArrayList<>();
        sheet.forEach(row -> { if (row.getRowNum() > 0) result.add(row.getCell(0).getStringCellValue()); });
        return result;
    }

    private String order(long device, long owner, String state, long created) {
        String order = uuid();
        assertEquals(1, db.update(ORDER_INSERT, order, owner, uuid(), state, created, device));
        return order;
    }

    private void bill(String order, String amount) {
        BigDecimal value = new BigDecimal(amount);
        db.update("INSERT INTO charge_bill(order_no,bill_no,created_ms,energy_kwh,electricity_fee,service_fee,parking_fee,discount_amount,payable)"
                + " VALUES(?,?,?,2.125,?,0,0,0,?)", order, uuid(), ms(DAY), value, value);
    }

    private void payment(String order, String amount, String state) {
        String number = uuid().replace("-", "");
        db.update("INSERT INTO payment_order(payment_no,order_no,tenant_id,active_order,app_id,seller_id,amount,state,created_ms,expires_ms,next_check_ms)"
                + " SELECT ?,order_no,tenant_id,?,'app','seller',?,?,0,0,0 FROM charge_order WHERE order_no=?",
                number, "PENDING".equals(state) ? order : null, new BigDecimal(amount), state, order);
        if ("PAID".equals(state)) db.update("INSERT INTO payment_record(payment_no,tenant_id,order_no,trade_no,amount,recorded_ms)"
                + " SELECT payment_no,tenant_id,order_no,?,amount,? FROM payment_order WHERE payment_no=?", uuid(), ms(DAY), number);
    }

    private long id(String sql, Object... params) { return db.queryForObject(sql, Long.class, params); }
    private static String uuid() { return UUID.randomUUID().toString(); }
    private static long ms(String date) { return LocalDate.parse(date).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli(); }
}
