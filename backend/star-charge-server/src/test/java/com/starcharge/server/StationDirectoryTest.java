package com.starcharge.server;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
    "spring.datasource.url=jdbc:h2:mem:stationdirectory;MODE=MySQL;DB_CLOSE_DELAY=-1",
    "spring.datasource.username=sa",
    "spring.datasource.password="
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
}
