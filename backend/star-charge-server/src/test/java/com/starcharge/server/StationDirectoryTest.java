package com.starcharge.server;

import java.math.BigDecimal;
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
