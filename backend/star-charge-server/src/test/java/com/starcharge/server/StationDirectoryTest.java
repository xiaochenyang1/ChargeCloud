package com.starcharge.server;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=${STATION_TEST_JDBC_URL:jdbc:h2:mem:stationdirectory;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${STATION_TEST_DB_USER:sa}",
    "spring.datasource.password=${STATION_TEST_DB_PASSWORD:}"
})
@AutoConfigureMockMvc
@Transactional
class StationDirectoryTest {
    @Autowired private MockMvc http;
    @Autowired private JdbcTemplate db;

    @BeforeEach
    void createStations() {
        db.update("INSERT INTO operator_tenant (id, tenant_code, name, enabled) VALUES " +
                "(1,'A','甲',TRUE), (2,'B','乙',TRUE), (3,'C','丙',FALSE)");
        db.update("INSERT INTO charge_station (id, tenant_id, station_code, name, city, address, published) VALUES " +
                "(11,1,'S01','甲站','杭州','甲路',TRUE), (12,1,'DRAFT','草稿','杭州','甲路',FALSE), " +
                "(13,3,'S01','停用运营商站','杭州','丙路',TRUE), (14,2,'S01','乙站','杭州','乙路',TRUE)");
    }

    @Test
    void listsPublishedStationsAcrossEnabledOperatorsInCursorOrder() throws Exception {
        http.perform(get("/api/v1/stations").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].id").value("11"))
                .andExpect(jsonPath("$.data.nextAfterId").value("11"));

        http.perform(get("/api/v1/stations").param("afterId", "11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].name").value("乙站"))
                .andExpect(jsonPath("$.data.nextAfterId").value(nullValue()));

        http.perform(get("/api/v1/stations").param("afterId", "14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)));
    }

    @Test
    void rejectsInvalidPagination() throws Exception {
        for (String size : new String[]{"0", "101", "abc"}) {
            http.perform(get("/api/v1/stations").param("size", size))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
        http.perform(get("/api/v1/stations").param("afterId", "-1"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
    }

    @Test
    void listsOnlyNearbyPublicStationsInDistanceOrderWithoutChangingTheDirectory() throws Exception {
        db.update("UPDATE charge_station SET latitude=30, longitude=120");
        db.update("UPDATE charge_station SET latitude=30.01 WHERE id=11");
        addStation(15, "120", "30.01", "OPEN");
        addStation(16, "120", "30", "CLOSED");
        addStation(17, "120", null, "OPEN");
        addStation(18, "120.3", "30", "OPEN");
        addStation(19, "120", "30.3", "OPEN");
        addStation(20, "181", "30", "OPEN");

        nearby("{\"longitude\":120,\"latitude\":30}")
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data[*].id", contains("14", "11", "15")))
                .andExpect(jsonPath("$.data[*].distanceMeters", contains(0, 1112, 1112)))
                .andExpect(jsonPath("$.data[0].name").value("乙站"))
                .andExpect(jsonPath("$.data[0].tenantId").doesNotExist());

        http.perform(get("/api/v1/stations").param("afterId", "15"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].id").value("17"))
                .andExpect(jsonPath("$.data.items[0].distanceMeters").doesNotExist());
    }

    @Test
    void handlesTheDateLineAndCapsResultsAcrossTheDirectory() throws Exception {
        for (int stationId = 40; stationId >= 20; stationId--) {
            addStation(stationId, "-179.99", "0", "OPEN");
        }
        addStation(41, "179.99", "0", "OPEN");

        nearby("{\"longitude\":179.99,\"latitude\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(20)))
                .andExpect(jsonPath("$.data[0].id").value("41"))
                .andExpect(jsonPath("$.data[1].id").value("20"))
                .andExpect(jsonPath("$.data[1].distanceMeters").value(2224))
                .andExpect(jsonPath("$.data[19].id").value("38"));
        nearby("{\"longitude\":180,\"latitude\":90}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void rejectsMissingMalformedOutOfRangeOrOverpreciseCoordinates() throws Exception {
        for (String body : new String[]{"", "{", "{}", "{\"longitude\":120}",
                "{\"longitude\":null,\"latitude\":0}", "{\"longitude\":181,\"latitude\":0}",
                "{\"longitude\":0,\"latitude\":-91}", "{\"longitude\":0.0000001,\"latitude\":0}",
                "{\"longitude\":\"abc\",\"latitude\":0}"}) {
            nearby(body).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
    }

    @Test
    void countsOnlyReadyUnoccupiedGunsAndFiltersBeforeCursorPagination() throws Exception {
        device(101, 11, "ONLINE", 3600, false);
        device(102, 11, "ONLINE", -3600, false);
        device(103, 11, "OFFLINE", 3600, false);
        device(104, 11, "ONLINE", 3600, true);
        device(105, 11, "ONLINE", null, false);
        device(106, 11, "ONLINE", 3600, false);
        gun(1001, 101, 120, "IDLE");
        gun(1002, 101, 60, "IDLE");
        gun(1003, 101, 500, "IDLE");
        occupy(1003);
        gun(1004, 101, 500, "CHARGING");
        gun(1005, 101, 500, "FAULT");
        gun(1006, 101, 500, "UNKNOWN");
        for (int deviceId = 102; deviceId <= 105; deviceId++) gun(1006 + deviceId, deviceId, 500, "IDLE");

        http.perform(get("/api/v1/stations"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("11", "14")))
                .andExpect(jsonPath("$.data.items[0].availability.deviceCount").value(6))
                .andExpect(jsonPath("$.data.items[0].availability.gunCount").value(10))
                .andExpect(jsonPath("$.data.items[0].availability.availableGunCount").value(2))
                .andExpect(jsonPath("$.data.items[0].availability.maxAvailablePowerKw").value(120))
                .andExpect(jsonPath("$.data.items[0].availability.qrToken").doesNotExist())
                .andExpect(jsonPath("$.data.items[1].availability.deviceCount").value(0))
                .andExpect(jsonPath("$.data.items[1].availability.availableGunCount").value(0))
                .andExpect(jsonPath("$.data.items[1].availability.maxAvailablePowerKw").value(nullValue()));

        addStation(15, "120", "30", "OPEN");
        for (int stationId = 12; stationId <= 15; stationId++) {
            device(stationId, stationId, "ONLINE", 3600, false);
            gun(stationId * 10, stationId, 120, "IDLE");
            gun(stationId * 10 + 1, stationId, 180, "IDLE");
        }
        http.perform(get("/api/v1/stations").param("minPowerKw", "120").param("minAvailableGuns", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("14")))
                .andExpect(jsonPath("$.data.nextAfterId").value("14"));
        http.perform(get("/api/v1/stations").param("minPowerKw", "120").param("minAvailableGuns", "2").param("afterId", "14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("15")))
                .andExpect(jsonPath("$.data.nextAfterId").value(nullValue()));
        http.perform(get("/api/v1/stations").param("minPowerKw", "121"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("14", "15")));
    }

    @Test
    void filtersNearbyBeforeTheDistanceLimitAndReturnsWholeStationTotals() throws Exception {
        db.update("UPDATE charge_station SET latitude=30, longitude=120");
        for (int stationId = 20; stationId <= 40; stationId++) addStation(stationId, "120", "30", "OPEN");
        addStation(41, "120", "30.05", "OPEN");
        device(41, 41, "ONLINE", 3600, false);
        gun(411, 41, 100, "IDLE");
        gun(412, 41, 120, "IDLE");

        nearby("{\"longitude\":120,\"latitude\":30,\"minPowerKw\":120}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].id", contains("41")))
                .andExpect(jsonPath("$.data[0].distanceMeters").value(5560))
                .andExpect(jsonPath("$.data[0].availability.availableGunCount").value(2));
        nearby("{\"longitude\":120,\"latitude\":30,\"minPowerKw\":120,\"minAvailableGuns\":2}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void rejectsInvalidAvailabilityFiltersOnBothEndpoints() throws Exception {
        for (String[] filter : new String[][]{{"minAvailableGuns", "-1"}, {"minAvailableGuns", "101"}, {"minAvailableGuns", "1.5"},
                {"minPowerKw", "-1"}, {"minPowerKw", "100000"}, {"minPowerKw", "7.001"}}) {
            http.perform(get("/api/v1/stations").param(filter[0], filter[1]))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
            nearby("{\"longitude\":120,\"latitude\":30,\"" + filter[0] + "\":" + filter[1] + "}")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
    }

    @Test
    void filtersByRegionBeforePagingAndMatchesOnlyUnambiguousLegacyCities() throws Exception {
        db.update("UPDATE charge_station SET city='杭州市' WHERE id=14");
        stationInRegion(15, "浙江省 / 杭州市 / 西湖区");
        stationInRegion(16, "浙江省 / 杭州市 / 滨江区");
        stationInRegion(17, "浙江省 / 宁波市 / 海曙区");
        stationInRegion(18, "宁波");
        stationInRegion(19, "浙江省外 / 杭州市 / 西湖区");
        stationInRegion(20, "省直辖县");
        stationInRegion(21, "河南省 / 省直辖县 / 济源市");
        http.perform(get("/api/v1/stations").param("regionCode", "330000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("11", "14", "15", "16", "17", "18")));
        http.perform(get("/api/v1/stations").param("regionCode", "330100").param("size", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("11", "14")))
                .andExpect(jsonPath("$.data.nextAfterId").value("14"));
        http.perform(get("/api/v1/stations").param("regionCode", "330100").param("afterId", "14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains("15", "16")))
                .andExpect(jsonPath("$.data.nextAfterId").value(nullValue()));
        http.perform(get("/api/v1/stations").param("regionCode", "330106"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[*].id", contains("15")));
        http.perform(get("/api/v1/stations").param("regionCode", "419000"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[*].id", contains("21")));
    }

    @Test
    void combinesRegionAndGunFiltersBeforeSelectingNearbyResults() throws Exception {
        for (int id = 20; id <= 40; id++) stationInRegion(id, "吉林省 / 长春市 / 朝阳区");
        stationInRegion(41, "北京市 / 朝阳区");
        stationInRegion(42, "北京市 / 朝阳区");
        stationInRegion(43, "北京");
        db.update("UPDATE charge_station SET latitude=30.01 WHERE id=41");
        device(41, 41, "ONLINE", 3600, false);
        gun(411, 41, 120, "IDLE");
        device(42, 42, "ONLINE", 3600, false);
        gun(421, 42, 30, "IDLE");

        nearby("{\"longitude\":120,\"latitude\":30,\"regionCode\":\"110105\",\"minPowerKw\":120}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[*].id", contains("41")));
        nearby("{\"longitude\":120,\"latitude\":30,\"regionCode\":\"110100\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data[*].id", contains("42", "43", "41")));
    }

    @Test
    void rejectsMalformedOrUnlistedRegionCodes() throws Exception {
        for (String region : new String[]{"", "33010", "3301%0", "999999"}) {
            http.perform(get("/api/v1/stations").param("regionCode", region))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
            nearby("{\"longitude\":120,\"latitude\":30,\"regionCode\":\"" + region + "\"}")
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
    }

    private void stationInRegion(int id, String region) {
        addStation(id, "120", "30", "OPEN");
        db.update("UPDATE charge_station SET city=? WHERE id=?", region, id);
    }

    @Test
    void showsPublicDetailsWithConnectorCountsAndOnlyTheEffectivePrice() throws Exception {
        db.update("UPDATE charge_station SET opening_hours='06:00–22:00', contact_phone='0571-55550000' WHERE id=11");
        device(101, 11, "ONLINE", 3600, false);
        device(102, 11, "ONLINE", 3600, true);
        device(103, 11, "ONLINE", -3600, false);
        gun(1001, 101, 7, "IDLE", "AC");
        gun(1002, 101, 120, "IDLE");
        gun(1003, 101, 180, "IDLE");
        occupy(1003);
        gun(1004, 102, 7, "IDLE", "AC");
        gun(1005, 103, 60, "IDLE");
        db.update("INSERT INTO charge_price_rule(id,station_id,name,version_no,effective_at) VALUES " +
                "(501,11,'生效费率',1,'2020-01-01 00:00:00'), (502,11,'预约费率',2,'2099-01-01 00:00:00')");
        db.update("INSERT INTO charge_price_period(rule_id,day_key,start_time,band,electricity_rate,service_rate) VALUES " +
                "(501,'DAILY','00:00','FLAT',0.8,0.3), (502,'DAILY','00:00','FLAT',8,3)");

        http.perform(get("/api/v1/stations/11/details"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.id").value("11"))
                .andExpect(jsonPath("$.data.address").value("甲路"))
                .andExpect(jsonPath("$.data.openingHours").value("06:00–22:00"))
                .andExpect(jsonPath("$.data.contactPhone").value("0571-55550000"))
                .andExpect(jsonPath("$.data.availability.deviceCount").value(3))
                .andExpect(jsonPath("$.data.availability.gunCount").value(5))
                .andExpect(jsonPath("$.data.availability.availableGunCount").value(2))
                .andExpect(jsonPath("$.data.availability.maxAvailablePowerKw").value(120))
                .andExpect(jsonPath("$.data.ac.gunCount").value(2))
                .andExpect(jsonPath("$.data.ac.availableGunCount").value(1))
                .andExpect(jsonPath("$.data.dc.gunCount").value(3))
                .andExpect(jsonPath("$.data.dc.availableGunCount").value(1))
                .andExpect(jsonPath("$.data.currentPrice.versionNo").value(1))
                .andExpect(jsonPath("$.data.currentPrice.electricityRate").value(0.8))
                .andExpect(jsonPath("$.data.currentPrice.serviceRate").value(0.3))
                .andExpect(jsonPath("$.data.tenantId").doesNotExist())
                .andExpect(jsonPath("$.data.devices").doesNotExist())
                .andExpect(jsonPath("$.data.ac.guns").doesNotExist());
    }

    @Test
    void returnsEmptyAggregatesAndNullPriceForAStationWithoutPublishedPricingOrEquipment() throws Exception {
        db.update("INSERT INTO charge_price_rule(station_id,name) VALUES(14,'未发布费率')");
        http.perform(get("/api/v1/stations/14/details"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.contactPhone").value(nullValue()))
                .andExpect(jsonPath("$.data.availability.deviceCount").value(0))
                .andExpect(jsonPath("$.data.ac.gunCount").value(0))
                .andExpect(jsonPath("$.data.dc.availableGunCount").value(0))
                .andExpect(jsonPath("$.data.currentPrice").value(nullValue()));
    }

    @Test
    void hidesNonPublicDetailsAndRejectsMalformedStationIds() throws Exception {
        addStation(15, "120", "30", "CLOSED");
        for (String id : new String[]{"12", "13", "15", "999"}) {
            http.perform(get("/api/v1/stations/{id}/details", id))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                    .andExpect(jsonPath("$.data").value(nullValue()));
        }
        for (String id : new String[]{"0", "-1", "abc", "9223372036854775808"}) {
            http.perform(get("/api/v1/stations/{id}/details", id))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"));
        }
    }

    private void device(int id, int stationId, String status, Integer heartbeatSeconds, boolean maintenance) {
        Timestamp until = heartbeatSeconds == null ? null : Timestamp.from(Instant.now().plusSeconds(heartbeatSeconds));
        db.update("INSERT INTO charge_device(id,tenant_id,station_id,device_code,name,connection_status,heartbeat_until,maintenance_enabled) " +
                        "SELECT ?,tenant_id,id,?,'测试设备',?,?,? FROM charge_station WHERE id=?",
                id, "D" + id, status, until, maintenance, stationId);
    }

    private void gun(int id, int deviceId, int power, String state) {
        gun(id, deviceId, power, state, "DC");
    }

    private void gun(int id, int deviceId, int power, String state, String connector) {
        db.update("INSERT INTO charge_gun(id,device_id,gun_no,connector_type,max_power_kw,gun_status,qr_token) VALUES(?,?,?,?,?,?,?)",
                id, deviceId, "G" + id, connector, power, state, UUID.randomUUID().toString());
    }

    private void occupy(int gunId) {
        db.update("INSERT INTO charge_owner(id,phone,password_hash) VALUES(91,'13900006543','test-only')");
        db.update("INSERT INTO charge_order(order_no,owner_id,client_request_id,station_id,tenant_id,device_id,gun_id,active_gun_id,"
                        + "station_name,device_code,gun_no,qr_token,price_version,band,electricity_rate,service_rate,state,created_ms)"
                        + " SELECT ?,91,?,d.station_id,d.tenant_id,d.id,g.id,g.id,'测试站',d.device_code,g.gun_no,g.qr_token,"
                        + "1,'FLAT',1,0,'PENDING_START',0 FROM charge_gun g JOIN charge_device d ON d.id=g.device_id WHERE g.id=?",
                UUID.randomUUID().toString(), UUID.randomUUID().toString(), gunId);
    }

    private ResultActions nearby(String body) throws Exception {
        return http.perform(post("/api/v1/stations/nearby").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void addStation(int stationId, String longitude, String latitude, String operatingStatus) {
        db.update("INSERT INTO charge_station (id, tenant_id, station_code, name, city, address, published, longitude, latitude, operating_status) " +
                        "VALUES (?, 1, ?, '测试站', '杭州', '甲路', TRUE, ?, ?, ?)",
                stationId, "S" + stationId, new BigDecimal(longitude),
                latitude == null ? null : new BigDecimal(latitude), operatingStatus);
    }
}
