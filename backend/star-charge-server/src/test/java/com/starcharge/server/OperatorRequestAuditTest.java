package com.starcharge.server;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.starcharge.server.admin.OperatorRequestAudit;
import com.starcharge.server.security.AdminTokens;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Collections;
import javax.sql.DataSource;
import javax.servlet.ServletException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@SpringBootTest(properties = {
    "spring.datasource.url=${REQUEST_AUDIT_IT_DB_URL:jdbc:h2:mem:operatorRequestAudit;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${REQUEST_AUDIT_IT_DB_USER:sa}",
    "spring.datasource.password=${REQUEST_AUDIT_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@Transactional
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorRequestAuditTest {
    private static final String TODAY = "2026-12-02";
    private static final String FIXTURE = "/api/v1/admin/operators/{tenantId}/request-fixture";
    private static final String LOG_INSERT = "INSERT INTO sys_admin_request_log(tenant_id,http_method,route_template,http_status,duration_ms,error_kind,create_time)"
            + " VALUES(?,?,?,?,?,?,?)";
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired AdminTokens tokens;
    @Autowired OperatorRequestAudit audit;
    @Autowired ObjectMapper json;
    private long tenant, otherTenant, operator, otherOperator, manager, station, otherStation;

    @TestConfiguration
    static class Fixtures {
        @Bean @Primary Clock requestAuditClock() { return Clock.fixed(Instant.parse(TODAY + "T02:00:00Z"), ZoneOffset.UTC); }
        @Bean FailureEndpoints failureEndpoints() { return new FailureEndpoints(); }
    }

    @TestComponent
    @RestController
    static class FailureEndpoints {
        @GetMapping(FIXTURE + "/handled")
        ResponseEntity<String> handled() { return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("response-private-marker"); }

        @GetMapping(FIXTURE + "/unhandled")
        String unhandled() { throw new IllegalStateException("exception-private-marker"); }
    }

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_admin.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        tenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        otherTenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        otherOperator = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        station = number("SELECT MIN(id) FROM charge_station WHERE tenant_id=?", tenant);
        otherStation = number("SELECT MIN(id) FROM charge_station WHERE tenant_id=?", otherTenant);
        db.update("INSERT INTO sys_admin(username,password_hash) VALUES('request_audit_manager','fixture')");
        manager = number("SELECT id FROM sys_admin WHERE username='request_audit_manager'");
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", manager, tenant);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='STATION_MANAGER'", manager, tenant);
        db.update("INSERT INTO sys_admin_station(admin_id,tenant_id,station_id) VALUES(?,?,?)", manager, tenant, station);
    }

    @Test
    void attributesOnlyVerifiedParentScopesAndStoresRouteTemplatesAndStatus() throws Exception {
        http.perform(auth(get("/api/v1/admin/stations/{id}", station).param("reference", "query-private-marker"), manager)).andExpect(status().isOk());
        http.perform(auth(get("/api/v1/admin/stations/{id}", station), otherOperator)).andExpect(status().isNotFound());
        http.perform(auth(get("/api/v1/admin/stations/{stationId}/devices", otherStation), otherOperator)).andExpect(status().isOk());
        http.perform(auth(post("/api/v1/admin/operators/{tenantId}/stations", tenant).contentType("application/json")
                .content("{\"ignored\":\"body-private-marker\"}"), operator)).andExpect(status().isBadRequest());
        http.perform(get("/api/v1/admin/stations/{id}", station)).andExpect(status().isUnauthorized());
        http.perform(query(tenant, manager)).andExpect(status().isNotFound());
        http.perform(query(tenant, otherOperator)).andExpect(status().isNotFound());
        http.perform(auth(get("/api/v1/admin/operators/{tenantId}/login-audit", tenant).param("from", TODAY).param("to", TODAY), operator))
                .andExpect(status().isOk());
        String payload = http.perform(query(tenant, operator)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[*].route", contains("/api/v1/admin/operators/{tenantId}/stations", "/api/v1/admin/stations/{id}")))
                .andExpect(jsonPath("$.data.items[*].status", contains(400, 200)))
                .andExpect(jsonPath("$.data.items[0].errorKind").value(nullValue()))
                .andExpect(jsonPath("$.data.items[1].createdAt").value(TODAY + "T10:00:00+08:00"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(!payload.contains("private-marker"));
        assertEquals(3, number("SELECT COUNT(*) FROM sys_admin_request_log"));
    }

    @Test
    void distinguishesFiveHundredResponsesFromUnhandledExceptionsAndPagesWithFilters() throws Exception {
        http.perform(auth(get(FIXTURE + "/handled", tenant), operator)).andExpect(status().isServiceUnavailable());
        assertThrows(ServletException.class, () -> http.perform(auth(get(FIXTURE + "/unhandled", tenant), operator)));
        http.perform(auth(get("/api/v1/admin/stations/{id}", station), operator)).andExpect(status().isOk());
        byte[] first = http.perform(query(tenant, operator).param("method", "GET").param("errorsOnly", "true").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].status").value(500))
                .andExpect(jsonPath("$.data.items[0].errorKind").value("UNHANDLED_EXCEPTION"))
                .andExpect(jsonPath("$.data.nextBeforeId").isString())
                .andReturn().getResponse().getContentAsByteArray();
        String cursor = json.readTree(first).at("/data/nextBeforeId").asText();
        String payload = http.perform(query(tenant, operator).param("method", "GET").param("status", "503").param("errorsOnly", "true")
                .param("beforeId", cursor)).andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].errorKind").value("SERVER_ERROR"))
                .andExpect(jsonPath("$.data.nextBeforeId").value(nullValue())).andReturn().getResponse().getContentAsString();
        assertTrue(!payload.contains("private-marker"));
        assertEquals(2, number("SELECT COUNT(*) FROM sys_admin_request_log WHERE error_kind IS NOT NULL"));
    }

    @Test
    void hidesExpiredRowsBeforeTheBoundedPurgeAndKeepsTheCutoffInclusive() throws Exception {
        LocalDateTime cutoff = LocalDateTime.parse("2026-11-02T10:00:00");
        db.batchUpdate(LOG_INSERT, Collections.nCopies(1003, new Object[] {tenant, "GET", "/expired", 200, 1, null, cutoff.minusSeconds(1)}));
        db.update(LOG_INSERT, tenant, "GET", "/retained", 200, 1, null, cutoff);
        http.perform(auth(get(path(tenant)).param("from", "2026-11-02").param("to", TODAY), operator)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].route", contains("/retained")));
        audit.purgeExpired();
        assertEquals(4, number("SELECT COUNT(*) FROM sys_admin_request_log"));
        audit.purgeExpired();
        assertEquals(1, number("SELECT COUNT(*) FROM sys_admin_request_log"));
    }

    @Test
    void rejectsInvalidFiltersAndDoesNotAuditAuditReads() throws Exception {
        http.perform(query(tenant, operator).param("method", "TRACE")).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator).param("status", "600")).andExpect(status().isBadRequest());
        http.perform(auth(get(path(tenant)).param("from", "2026-11-01").param("to", TODAY), operator)).andExpect(status().isBadRequest());
        http.perform(auth(get(path(tenant) + "/").param("from", TODAY).param("to", TODAY), operator)).andExpect(status().isOk());
        assertEquals(0, number("SELECT COUNT(*) FROM sys_admin_request_log"));
    }

    private MockHttpServletRequestBuilder query(long scope, long actor) {
        return auth(get(path(scope)).param("from", TODAY).param("to", TODAY), actor);
    }

    private MockHttpServletRequestBuilder auth(MockHttpServletRequestBuilder request, long actor) {
        return request.header("Authorization", "Bearer " + tokens.issue(actor));
    }

    private static String path(long scope) { return "/api/v1/admin/operators/" + scope + "/request-audit"; }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
}
