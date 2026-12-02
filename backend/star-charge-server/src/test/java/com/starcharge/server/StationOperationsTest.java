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
import org.apache.poi.ss.usermodel.Row;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(properties = {
    "spring.datasource.url=${STATION_OPS_IT_DB_URL:jdbc:h2:mem:stationOperations;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${STATION_OPS_IT_DB_USER:sa}",
    "spring.datasource.password=${STATION_OPS_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class StationOperationsTest {
    private static final String DASHBOARD = "/api/v1/admin/operations-dashboard";
    private static final String FIRST = "2024-02-28", LEAP = "2024-02-29", LAST = "2024-03-01", NEXT = "2024-03-02";
    private static final String PAID_ORDER = "11111111-0000-0000-0000-000000000001";
    private static final String LARGE_DAY = "2024-04-01", LARGE_AMOUNT = "1543210987654321.23";
    private static final String TARIFF_FIRST = "2024-09-01", TARIFF_SECOND = "2024-09-02", TARIFF_EMPTY = "2024-09-03";
    private static final String COUPON_SECOND = "2024-03-03", COUPON_EMPTY = "2024-03-04", COUPON_AFTER = "2024-03-05";
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired AdminTokens tokens;
    @Autowired StationManagementService managers;
    @Autowired DataSource source;
    private long station, outsiderStation, operator, outsider, manager;
    private long tenant, outsiderTenant, draft, secondStation;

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
        tenant = id("SELECT tenant_id FROM charge_device WHERE id=?", localDevice);
        outsiderTenant = id("SELECT tenant_id FROM charge_device WHERE id=?", foreignDevice);
        draft = id("SELECT id FROM charge_station WHERE tenant_id=? AND station_code='DRAFT'", tenant);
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
        seedTariffs(localDevice, foreignDevice);
        seedCoupons(localDevice, foreignDevice);
        db.update("INSERT INTO device_alarm(device_id,kind,gun_no,source,state,opened_ms,recovered_ms,active_slot)"
                        + " VALUES(?,'GUN_FAULT','01','DEVICE_REPORT','CLOSED',?,?,NULL),"
                        + " (?,'OFFLINE','','HEARTBEAT_TIMEOUT','OPEN',?,NULL,1),"
                        + " (?,'GUN_FAULT','01','DEVICE_REPORT','OPEN',?,NULL,1),"
                        + " (?,'OFFLINE','','HEARTBEAT_TIMEOUT','OPEN',?,NULL,1)",
                localDevice, ms(FIRST), ms(LEAP), localDevice, ms(LAST), localDevice, ms(NEXT), foreignDevice, ms(FIRST));
        db.update("INSERT INTO charge_station(tenant_id,station_code,name,city,address,published)"
                + " VALUES(?,'S02','排行示例站','杭州','示例路 4 号',TRUE)", tenant);
        secondStation = id("SELECT id FROM charge_station WHERE tenant_id=? AND station_code='S02'", tenant);
        db.update("INSERT INTO charge_device(tenant_id,station_id,device_code,name) VALUES(?,?,'RANK-PILE','排行示例桩')", tenant, secondStation);
        long secondDevice = id("SELECT id FROM charge_device WHERE device_code='RANK-PILE'");
        db.update("INSERT INTO charge_gun(device_id,gun_no,connector_type,max_power_kw,qr_token) VALUES(?,'01','DC',60,?)",
                secondDevice, UUID.randomUUID().toString());
        String secondOrder = order(secondDevice, "COMPLETED", ms(FIRST), ms(FIRST) + 10);
        bill(secondOrder, ms(FIRST) + 50, "3.500", "8.50");
        payment(secondOrder, ms(FIRST) + 50, "8.50");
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

    @Test
    void dashboardMatchesExistingReportsAndDoesNotExpandStationGrants() throws Exception {
        JsonNode data = payload(dashboard(operator, FIRST, LAST).andExpect(header().string("Cache-Control", "no-store")));
        assertEquals(3, data.path("stationCount").asInt());
        assertFigures(data.path("total"), null, 3, 3, "11.249", "13.96", "5.46", "8.50", 2, 1);
        assertEquals(payload(operatorQuery(operator, tenant, "", FIRST, LAST)).path("total"), data.path("total"));
        assertFigures(data.at("/days/0"), FIRST, 2, 1, "3.500", "8.50", "2.00", "6.50", 1, 1);
        assertRanked(data, 0, secondStation, "8.50");
        JsonNode stationOnly = payload(dashboard(manager, FIRST, LAST));
        assertEquals(1, stationOnly.path("stationCount").asInt());
        assertEquals(payload(query(station, manager, "", FIRST, LAST)).path("days"), stationOnly.path("days"));
        assertRanked(stationOnly, 0, station, "0.00");
        JsonNode foreign = payload(dashboard(outsider, FIRST, LAST));
        assertFigures(foreign.path("total"), null, 1, 1, "99.123", "50.00", "0.00", "50.00", 1, 0);
    }

    @Test
    @Transactional
    void dashboardKeepsEquipmentSnapshotSeparateFromDatesAndCapsRankingOnly() throws Exception {
        db.update("UPDATE charge_device SET connection_status='ONLINE',heartbeat_until=TIMESTAMPADD(DAY,1,CURRENT_TIMESTAMP(3)),"
                + "maintenance_enabled=TRUE WHERE station_id=?", station);
        db.update("UPDATE charge_device SET connection_status='ONLINE',heartbeat_until=TIMESTAMPADD(DAY,-1,CURRENT_TIMESTAMP(3))"
                + " WHERE station_id=?", secondStation);
        for (int index = 0; index < 12; index++) db.update("INSERT INTO charge_station(tenant_id,station_code,name,city,address)"
                + " VALUES(?,?,?,'杭州','测试路')", tenant, "DASH-" + index, "新增零活动站" + index);
        JsonNode ranked = payload(dashboard(operator, FIRST, FIRST));
        assertEquals(15, ranked.path("stationCount").asInt());
        assertEquals(10, ranked.path("ranking").size());
        assertRanked(ranked, 0, secondStation, "8.50");
        assertRanked(ranked, 1, draft, "0.00");
        assertFigures(ranked.path("total"), null, 2, 1, "3.500", "8.50", "2.00", "6.50", 1, 1);
        assertEquals(json.readTree("{\"devices\":2,\"online\":1,\"offline\":1,\"maintenance\":1}"), ranked.path("equipment"));
        JsonNode emptyDays = payload(dashboard(operator, "2024-05-01", "2024-05-31"));
        assertEquals(31, emptyDays.path("days").size());
        assertFigures(emptyDays.at("/days/30"), "2024-05-31", 0, 0, "0.000", "0.00", "0.00", "0.00", 0, 0);
        assertEquals(ranked.path("equipment"), emptyDays.path("equipment"));
        assertEquals(1, payload(dashboard(manager, FIRST, FIRST)).at("/equipment/devices").asInt());
    }

    @Test
    @Transactional
    void dashboardRejectsInvalidRangesAndReturnsZeroWithoutStationAccess() throws Exception {
        http.perform(get(DASHBOARD).param("from", FIRST).param("to", LAST)).andExpect(status().isUnauthorized());
        dashboard(operator, LAST, FIRST).andExpect(status().isBadRequest());
        dashboard(operator, "2024-02-30", LAST).andExpect(status().isBadRequest());
        dashboard(operator, "2024-05-01", "2024-06-01").andExpect(status().isBadRequest());
        db.update("DELETE FROM sys_admin_station WHERE admin_id=?", manager);
        JsonNode result = payload(dashboard(manager, FIRST, FIRST));
        assertEquals(0, result.path("stationCount").asInt());
        assertEquals(0, result.path("ranking").size());
        assertEquals(0, result.at("/equipment/devices").asInt());
        assertFigures(result.at("/days/0"), FIRST, 0, 0, "0.000", "0.00", "0.00", "0.00", 0, 0);
    }

    @Test
    void operatorTotalsIncludeHiddenAndZeroActivityStationsAndDoNotDependOnRankingLimit() throws Exception {
        JsonNode data = payload(operatorQuery(operator, tenant, "", FIRST, FIRST));
        assertEquals(3, data.path("stationCount").asInt());
        assertEquals(20, data.path("limit").asInt());
        assertEquals("NET_AMOUNT", data.path("metric").asText());
        assertFigures(data.path("total"), null, 2, 1, "3.500", "8.50", "2.00", "6.50", 1, 1);
        assertRanked(data, 0, secondStation, "8.50");
        assertRanked(data, 1, draft, "0.00");
        assertRanked(data, 2, station, "-2.00");
        JsonNode local = payload(query(station, operator, "", FIRST, FIRST)).path("total");
        for (String key : new String[] {"createdOrders", "billedOrders", "energyKwh", "paidAmount", "refundedAmount", "netAmount", "alarms", "faultAlarms"}) {
            assertEquals(local.path(key), data.at("/ranking/2").path(key), key);
        }
        JsonNode top = payload(operatorQuery(operator, tenant, "", FIRST, FIRST, "NET_AMOUNT", "1"));
        assertEquals(data.path("total"), top.path("total"));
        assertEquals(1, top.path("ranking").size());
        assertEquals(data.at("/ranking/0"), top.at("/ranking/0"));
        JsonNode alternate = payload(operatorQuery(operator, tenant, "", FIRST, FIRST, "ALARMS", "100"));
        assertEquals("ALARMS", alternate.path("metric").asText());
        assertRanked(alternate, 0, station, "-2.00");
        assertRanked(alternate, 1, draft, "0.00");
        assertRanked(alternate, 2, secondStation, "8.50");
        assertEquals(data.path("total"), alternate.path("total"));
    }

    @Test
    void operatorQueryAndExportRequireOwnTenantAndRejectInvalidFilters() throws Exception {
        for (String suffix : new String[] {"", "/export"}) {
            http.perform(get(operatorPath(tenant, suffix)).param("from", FIRST).param("to", LAST)).andExpect(status().isUnauthorized());
            operatorQuery(outsider, tenant, suffix, FIRST, LAST).andExpect(status().isNotFound());
            operatorQuery(operator, outsiderTenant, suffix, FIRST, LAST).andExpect(status().isNotFound());
            operatorQuery(manager, tenant, suffix, FIRST, LAST).andExpect(status().isNotFound());
            operatorQuery(operator, tenant, suffix, LAST, FIRST).andExpect(status().isBadRequest());
            operatorQuery(operator, tenant, suffix, FIRST, LAST, "UNKNOWN", "20").andExpect(status().isBadRequest());
            operatorQuery(operator, tenant, suffix, FIRST, LAST, "NET_AMOUNT", "0").andExpect(status().isBadRequest());
            operatorQuery(operator, tenant, suffix, FIRST, LAST, "NET_AMOUNT", "101").andExpect(status().isBadRequest());
        }
        JsonNode foreign = payload(operatorQuery(outsider, outsiderTenant, "", FIRST, LAST));
        assertEquals(1, foreign.path("stationCount").asInt());
        assertFigures(foreign.path("total"), null, 1, 1, "99.123", "50.00", "0.00", "50.00", 1, 0);
        assertRanked(foreign, 0, outsiderStation, "50.00");
    }

    @Test
    void operatorWorkbookMatchesApiFiltersAndAuditsSuccessfulExport() throws Exception {
        JsonNode report = payload(operatorQuery(operator, tenant, "", LARGE_DAY, LARGE_DAY, "PAID_AMOUNT", "1"));
        assertEquals(LARGE_AMOUNT, report.at("/total/netAmount").textValue());
        byte[] bytes = operatorQuery(operator, tenant, "/export", LARGE_DAY, LARGE_DAY, "PAID_AMOUNT", "1")
                .andExpect(status().isOk()).andExpect(content().contentType(FinancialReportController.XLSX))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet ranking = workbook.getSheet("站点排行"), summary = workbook.getSheet("运营汇总");
            assertEquals(1, ranking.getLastRowNum());
            assertEquals(report.at("/ranking/0/rank").asInt(), ranking.getRow(1).getCell(0).getNumericCellValue(), 0.0);
            assertEquals(report.at("/ranking/0/stationId").textValue(), ranking.getRow(1).getCell(1).getStringCellValue());
            assertEquals(LARGE_AMOUNT, ranking.getRow(1).getCell(8).getStringCellValue());
            assertEquals(3.0, summary.getRow(2).getCell(1).getNumericCellValue(), 0.0);
            assertEquals("本地实收", summary.getRow(2).getCell(5).getStringCellValue());
            assertEquals(LARGE_AMOUNT, summary.getRow(5).getCell(5).getStringCellValue());
        }
        assertEquals(1L, id("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND tenant_id=? AND station_id IS NULL"
                + " AND operation='OPERATOR_OPERATIONS_EXPORT' AND reason=?", operator, tenant,
                LARGE_DAY + " ~ " + LARGE_DAY + " / PAID_AMOUNT / 1"));
    }

    @Test
    void tariffAnalysisUsesBilledBandAndExactOriginalAmountsOnSessionEndDay() throws Exception {
        JsonNode report = payload(tariffQuery(station, operator, "", TARIFF_FIRST, TARIFF_EMPTY));
        assertEquals(3, report.path("days").size());
        assertTariff(report.path("total"), 4, "6.766", "0.9113533", "0.3144130", "1.2257663");
        assertEquals("PEAK", report.at("/bands/0/band").textValue());
        assertTariff(report.at("/days/0/bands/0"), 1, "1.111", "0.1370974", "0.2468642", "0.3839616");
        assertTariff(report.at("/days/0/bands/1"), 1, "2.222", "0.7405926", "0.0002222", "0.7408148");
        assertTariff(report.at("/days/1/bands/2"), 1, "3.333", "0.0336633", "0.0673266", "0.1009899");
        assertEquals("OTHER", report.at("/bands/3/band").textValue());
        assertTariff(report.at("/days/1/bands/3"), 1, "0.100", "0.0000000", "0.0000000", "0.0000000");
        assertTariff(report.at("/days/2/bands/0"), 0, "0.000", "0.0000000", "0.0000000", "0.0000000");
        assertEquals(report.at("/days/0"), payload(tariffQuery(station, operator, "", TARIFF_FIRST, TARIFF_FIRST)).at("/days/0"));
        assertEquals(0, payload(tariffQuery(station, operator, "", "2024-08-31", "2024-08-31")).at("/total/segmentCount").asInt(-1));
        assertEquals("50.000", payload(tariffQuery(outsiderStation, outsider, "", TARIFF_FIRST, TARIFF_EMPTY)).at("/total/energyKwh").textValue());
    }

    @Test
    void tariffAnalysisQueryAndExportUseSameStationGrantsAndValidateRange() throws Exception {
        for (String suffix : new String[] {"", "/export"}) {
            http.perform(get(tariffPath(station, suffix)).param("from", TARIFF_FIRST).param("to", TARIFF_EMPTY)).andExpect(status().isUnauthorized());
            tariffQuery(station, outsider, suffix, TARIFF_FIRST, TARIFF_EMPTY).andExpect(status().isNotFound());
            tariffQuery(outsiderStation, operator, suffix, TARIFF_FIRST, TARIFF_EMPTY).andExpect(status().isNotFound());
            tariffQuery(draft, manager, suffix, TARIFF_FIRST, TARIFF_EMPTY).andExpect(status().isNotFound());
            tariffQuery(station, manager, suffix, TARIFF_FIRST, TARIFF_EMPTY).andExpect(status().isOk());
            tariffQuery(station, operator, suffix, TARIFF_EMPTY, TARIFF_FIRST).andExpect(status().isBadRequest());
            tariffQuery(station, operator, suffix, TARIFF_FIRST, "2024-10-02").andExpect(status().isBadRequest());
        }
        assertEquals(31, payload(tariffQuery(draft, operator, "", TARIFF_FIRST, "2024-10-01")).path("days").size());
    }

    @Test
    void tariffWorkbookPreservesSubCentValuesAndAuditsExport() throws Exception {
        byte[] bytes = tariffQuery(station, operator, "/export", TARIFF_FIRST, TARIFF_EMPTY).andExpect(status().isOk())
                .andExpect(content().contentType(FinancialReportController.XLSX)).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet summary = workbook.getSheet("时段汇总"), days = workbook.getSheet("每日时段明细");
            assertEquals(12, days.getLastRowNum());
            assertEquals(TARIFF_FIRST, days.getRow(1).getCell(0).getStringCellValue());
            assertEquals("峰", days.getRow(1).getCell(1).getStringCellValue());
            assertEquals(0.1370974, days.getRow(1).getCell(4).getNumericCellValue(), 0.00000001);
            assertEquals("#,##0.0000000", days.getRow(1).getCell(4).getCellStyle().getDataFormatString());
            assertEquals(1.2257663, summary.getRow(4).getCell(5).getNumericCellValue(), 0.00000001);
        }
        assertEquals(1L, id("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND station_id=?"
                + " AND operation='STATION_TARIFF_ANALYSIS_EXPORT' AND reason=?", operator, station, TARIFF_FIRST + " ~ " + TARIFF_EMPTY));
    }

    @Test
    void couponAnalysisSeparatesEventDatesAndCutoffWithoutCountingRefundsOrFaceValues() throws Exception {
        JsonNode report = payload(couponQuery(station, operator, "", NEXT, COUPON_EMPTY));
        assertCoupon(report.path("total"), 3, 2, 1, "3.34", "33.33");
        assertEquals(3, report.path("days").size());
        assertEquals(NEXT, report.at("/days/0/day").asText());
        assertCoupon(report.at("/days/0"), 2, 1, 1, "1.00", "50.00");
        assertCoupon(report.at("/days/1"), 1, 1, 0, "2.34", "0.00");
        assertCoupon(report.at("/days/2"), 0, 0, 0, "0.00", null);
        assertEquals("MANUAL", report.at("/sources/0/source").asText());
        assertCoupon(report.at("/sources/0"), 1, 1, 0, "1.00", "0.00");
        assertEquals("CAMPAIGN", report.at("/sources/1/source").asText());
        assertCoupon(report.at("/sources/1"), 1, 1, 1, "2.34", "100.00");
        assertEquals("MEMBERSHIP_GIFT", report.at("/sources/2/source").asText());
        assertCoupon(report.at("/sources/2"), 1, 0, 0, "0.00", "0.00");
        assertCoupon(payload(couponQuery(station, operator, "", NEXT, NEXT)).path("total"), 2, 1, 0, "1.00", "0.00");
        assertCoupon(payload(couponQuery(station, operator, "", COUPON_AFTER, COUPON_AFTER)).path("total"), 0, 1, 0, "3.21", null);
        assertCoupon(payload(couponQuery(outsiderStation, outsider, "", NEXT, COUPON_EMPTY)).path("total"), 1, 0, 0, "0.00", "0.00");
    }

    @Test
    void couponAnalysisProtectsQueryAndExportWithSameStationPermission() throws Exception {
        for (String suffix : new String[] {"", "/export"}) {
            http.perform(get(couponPath(station, suffix)).param("from", NEXT).param("to", COUPON_EMPTY)).andExpect(status().isUnauthorized());
            couponQuery(station, outsider, suffix, NEXT, COUPON_EMPTY).andExpect(status().isNotFound());
            couponQuery(draft, manager, suffix, NEXT, COUPON_EMPTY).andExpect(status().isNotFound());
            couponQuery(station, manager, suffix, NEXT, COUPON_EMPTY).andExpect(status().isOk());
            couponQuery(station, operator, suffix, COUPON_EMPTY, NEXT).andExpect(status().isBadRequest());
            couponQuery(station, operator, suffix, NEXT, "2024-04-02").andExpect(status().isBadRequest());
        }
        JsonNode empty = payload(couponQuery(draft, operator, "", NEXT, "2024-04-01"));
        assertEquals(31, empty.path("days").size());
        assertCoupon(empty.path("total"), 0, 0, 0, "0.00", null);
    }

    @Test
    void couponWorkbookPreservesAmountsAndPercentagesAndAuditsDownload() throws Exception {
        byte[] bytes = couponQuery(station, operator, "/export", NEXT, COUPON_EMPTY).andExpect(status().isOk())
                .andExpect(content().contentType(FinancialReportController.XLSX)).andExpect(header().string("Cache-Control", "no-store"))
                .andReturn().getResponse().getContentAsByteArray();
        try (Workbook workbook = WorkbookFactory.create(new ByteArrayInputStream(bytes))) {
            Sheet summary = workbook.getSheet("渠道汇总"), days = workbook.getSheet("每日明细");
            assertEquals(3, days.getLastRowNum());
            assertEquals(COUPON_SECOND, days.getRow(2).getCell(0).getStringCellValue());
            assertEquals(2.34, days.getRow(2).getCell(3).getNumericCellValue(), 0.000001);
            assertNull(days.getRow(3).getCell(5, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL));
            assertEquals(3.34, summary.getRow(4).getCell(3).getNumericCellValue(), 0.000001);
            assertEquals(0.3333, summary.getRow(4).getCell(5).getNumericCellValue(), 0.000001);
            assertEquals("0.00%", summary.getRow(4).getCell(5).getCellStyle().getDataFormatString());
        }
        assertEquals(1L, id("SELECT COUNT(*) FROM sys_operation_log WHERE admin_id=? AND station_id=?"
                + " AND operation='STATION_COUPON_ANALYSIS_EXPORT' AND reason=?", operator, station, NEXT + " ~ " + COUPON_EMPTY));
    }

    private static void assertCoupon(JsonNode figures, int issued, int redeemed, int issuedRedeemed, String amount, String percent) {
        assertEquals(issued, figures.path("issuedCount").asInt(-1));
        assertEquals(redeemed, figures.path("redeemedCount").asInt(-1));
        assertEquals(issuedRedeemed, figures.path("issuedRedeemedCount").asInt(-1));
        assertEquals(amount, figures.path("discountAmount").textValue());
        JsonNode rate = figures.path("issuedRedemptionPercent");
        if (percent == null) assertTrue(rate.isNull());
        else assertEquals(percent, rate.textValue());
    }

    private void seedCoupons(long localDevice, long foreignDevice) {
        long first = ms(NEXT), second = ms(COUPON_SECOND), after = ms(COUPON_AFTER);
        long until = ms("2024-03-06"), owner = id("SELECT id FROM charge_owner WHERE phone='13900006543'");
        manualCoupon(station, owner, operator, PAID_ORDER, first - 1, until, PAID_ORDER, first);
        String late = discountedOrder(localDevice, after, "3.21");
        manualCoupon(station, owner, operator, PAID_ORDER, second, until, late, after);
        String foreign = order(foreignDevice, "AWAITING_REVIEW", first, first + 1000);
        manualCoupon(outsiderStation, owner, outsider, foreign, first + 2000, until, null, null);

        String campaignKey = UUID.randomUUID().toString();
        db.update("INSERT INTO charge_coupon_campaign(tenant_id,station_id,published_by,request_id,name,amount,pay_percent,minimum_amount,"
                + "valid_days,quantity,remaining,published_ms,claim_until_ms,level_reserved,benefit_revision,min_level_rank)"
                + " VALUES(?,?,?,?,'等级券',NULL,80,0,5,10,9,?,?,TRUE,1,1)", tenant, station, operator, campaignKey, first - 1000, until);
        long campaign = id("SELECT id FROM charge_coupon_campaign WHERE request_id=?", campaignKey);
        String redeemed = discountedOrder(localDevice, second, "2.34");
        db.update("INSERT INTO charge_owner_coupon(coupon_no,station_id,owner_id,campaign_id,name,amount,pay_percent,minimum_amount,"
                + "issued_ms,expires_ms,used_order,used_ms) VALUES(?,?,?,?,'等级券',NULL,80,0,?,?,?,?)",
                UUID.randomUUID().toString(), station, owner, campaign, first, until, redeemed, second);

        db.update("INSERT INTO member_coupon_offer(tenant_id,station_id,station_name,name,amount,minimum_amount,valid_days)"
                + " VALUES(?,?,'测试站','报表套餐券',30,0,5)", tenant, station);
        long gift = id("SELECT id FROM member_coupon_offer WHERE tenant_id=? AND name='报表套餐券'", tenant);
        String planKey = UUID.randomUUID().toString();
        db.update("INSERT INTO member_plan(tenant_id,request_id,name,price,duration_days,benefits,gift_coupon_id)"
                + " VALUES(?,?,'报表套餐',19.90,30,'赠券',?)", tenant, planKey, gift);
        long plan = id("SELECT id FROM member_plan WHERE request_id=?", planKey);
        String purchase = "M" + UUID.randomUUID().toString().replace("-", "");
        db.update("INSERT INTO member_purchase(purchase_no,owner_id,tenant_id,plan_id,plan_revision,request_id,plan_name,price,duration_days,"
                + "benefits,state,created_ms,trade_no,recorded_ms,starts_ms,ends_ms,gift_coupon_id)"
                + " VALUES(?,?,?,?,1,?,'报表套餐',19.90,30,'赠券','PAID',?,?,?,?,?,?)",
                purchase, owner, tenant, plan, UUID.randomUUID().toString(), first - 1, purchase, first + 1, first + 1, until, gift);
        db.update("INSERT INTO charge_owner_coupon(coupon_no,station_id,owner_id,membership_purchase_no,gift_coupon_id,name,amount,"
                + "minimum_amount,issued_ms,expires_ms) VALUES(?,?,?,?,?,'报表套餐券',30,0,?,?)",
                UUID.randomUUID().toString(), station, owner, purchase, gift, first + 1, until);
    }

    private String discountedOrder(long device, long used, String discount) {
        String number = order(device, "PENDING_PAYMENT", used - 2000, used - 1000);
        bill(number, used, "10.000", "10.00");
        BigDecimal amount = new BigDecimal(discount);
        db.update("UPDATE charge_bill SET discount_amount=?,payable=? WHERE order_no=?",
                amount, new BigDecimal("10.00").subtract(amount), number);
        return number;
    }

    private void manualCoupon(long stationId, long owner, long actor, String order, long issued, long expires, String usedOrder, Long used) {
        db.update("INSERT INTO charge_owner_coupon(coupon_no,station_id,owner_id,source_order,issued_by,request_id,name,amount,"
                + "minimum_amount,issued_ms,expires_ms,used_order,used_ms) VALUES(?,?,?,?,?,?,'人工券',20,0,?,?,?,?)",
                UUID.randomUUID().toString(), stationId, owner, order, actor, UUID.randomUUID().toString(), issued, expires, usedOrder, used);
    }

    private static void assertTariff(JsonNode item, int segments, String energy, String electricity, String service, String gross) {
        assertEquals(segments, item.path("segmentCount").asInt(-1));
        assertEquals(energy, item.path("energyKwh").textValue());
        assertEquals(electricity, item.path("electricityAmount").textValue());
        assertEquals(service, item.path("serviceAmount").textValue());
        assertEquals(gross, item.path("grossAmount").textValue());
    }

    private void seedTariffs(long localDevice, long foreignDevice) {
        long first = ms(TARIFF_FIRST), second = ms(TARIFF_SECOND);
        String crossDay = order(localDevice, "COMPLETED", first - 1000, first + 1000);
        bill(crossDay, ms(TARIFF_EMPTY), "3.333", "1.13");
        db.update("UPDATE charge_bill SET electricity_fee=0.88,service_fee=0.25,discount_amount=1.13,payable=0 WHERE order_no=?", crossDay);
        tariffSegment(crossDay, first - 1000, first + 500, "PEAK", "0.000", "1.111", "0.1234", "0.2222");
        tariffSegment(crossDay, first + 500, first + 1000, "FLAT", "1.111", "3.333", "0.3333", "0.0001");
        String atMidnight = order(localDevice, "PENDING_PAYMENT", second - 500, second);
        bill(atMidnight, second, "3.433", "0.10");
        tariffSegment(atMidnight, second - 500, second - 250, "VALLEY", "0.000", "3.333", "0.0101", "0.0202");
        tariffSegment(atMidnight, second - 250, second, "LEGACY", "3.333", "3.433", "0.0000", "0.0000");
        order(localDevice, "AWAITING_REVIEW", second, second + 1000);
        String noDetail = order(localDevice, "COMPLETED", second, second + 500);
        bill(noDetail, second + 600, "20.000", "10.00");
        String foreign = order(foreignDevice, "PENDING_PAYMENT", first, first + 500);
        bill(foreign, first + 600, "50.000", "50.00");
        tariffSegment(foreign, first, first + 500, "PEAK", "0.000", "50.000", "1.0000", "0.0000");
    }

    private void tariffSegment(String order, long from, long until, String band, String startKwh, String endKwh,
            String electricityRate, String serviceRate) {
        BigDecimal start = new BigDecimal(startKwh), end = new BigDecimal(endKwh), delta = end.subtract(start);
        BigDecimal electricity = new BigDecimal(electricityRate), service = new BigDecimal(serviceRate);
        db.update("INSERT INTO charge_order_detail(order_no,from_ms,until_ms,band,start_kwh,end_kwh,electricity_rate,service_rate,electricity_amount,service_amount)"
                        + " VALUES(?,?,?,?,?,?,?,?,?,?)", order, from, until, band, start, end, electricity, service,
                delta.multiply(electricity), delta.multiply(service));
    }

    private static void assertRanked(JsonNode report, int index, long station, String net) {
        JsonNode row = report.path("ranking").path(index);
        assertEquals(index + 1, row.path("rank").asInt());
        assertEquals(Long.toString(station), row.path("stationId").textValue());
        assertEquals(net, row.path("netAmount").textValue());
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

    private static String tariffPath(long station, String suffix) { return "/api/v1/admin/stations/" + station + "/tariff-analysis" + suffix; }

    private ResultActions tariffQuery(long station, long actor, String suffix, String from, String to) throws Exception {
        return http.perform(get(tariffPath(station, suffix)).param("from", from).param("to", to)
                .header("Authorization", "Bearer " + tokens.issue(actor)));
    }

    private static String operatorPath(long tenant, String suffix) { return "/api/v1/admin/operators/" + tenant + "/operations" + suffix; }

    private static String couponPath(long station, String suffix) { return "/api/v1/admin/stations/" + station + "/coupon-analysis" + suffix; }

    private ResultActions couponQuery(long station, long actor, String suffix, String from, String to) throws Exception {
        return http.perform(get(couponPath(station, suffix)).param("from", from).param("to", to)
                .header("Authorization", "Bearer " + tokens.issue(actor)));
    }

    private ResultActions operatorQuery(long actor, long tenant, String suffix, String from, String to, String... ranking) throws Exception {
        MockHttpServletRequestBuilder request = get(operatorPath(tenant, suffix)).param("from", from).param("to", to)
                .header("Authorization", "Bearer " + tokens.issue(actor));
        if (ranking.length > 0) request.param("metric", ranking[0]).param("limit", ranking[1]);
        return http.perform(request);
    }

    private ResultActions dashboard(long actor, String from, String to) throws Exception {
        return http.perform(get(DASHBOARD).param("from", from).param("to", to)
                .header("Authorization", "Bearer " + tokens.issue(actor)));
    }

    private JsonNode payload(ResultActions response) throws Exception {
        return json.readTree(response.andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data");
    }
}
