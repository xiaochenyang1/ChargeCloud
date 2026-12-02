package com.starcharge.server;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.starcharge.server.security.AdminTokens;
import java.time.LocalDateTime;
import javax.sql.DataSource;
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
    "spring.datasource.url=${AUDIT_IT_DB_URL:jdbc:h2:mem:operatorAudit;MODE=MySQL;DB_CLOSE_DELAY=-1}",
    "spring.datasource.username=${AUDIT_IT_DB_USER:sa}",
    "spring.datasource.password=${AUDIT_IT_DB_PASSWORD:}", "billing.worker.enabled=false"
})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OperatorAuditTest {
    private static final String FROM = "2024-02-29", TO = "2024-03-01";
    @Autowired DataSource source;
    @Autowired JdbcTemplate db;
    @Autowired MockMvc http;
    @Autowired AdminTokens tokens;
    private long tenant, otherTenant, station, otherStation, operator, otherOperator, manager, platform;

    @BeforeAll
    void seed() {
        ResourceDatabasePopulator fixtures = new ResourceDatabasePopulator(new ClassPathResource("fixtures/demo.sql"),
                new ClassPathResource("fixtures/demo_admin.sql"));
        fixtures.setSqlScriptEncoding("UTF-8");
        fixtures.execute(source);
        tenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_A'");
        otherTenant = number("SELECT id FROM operator_tenant WHERE tenant_code='DEMO_B'");
        station = number("SELECT MIN(id) FROM charge_station WHERE tenant_id=?", tenant);
        otherStation = number("SELECT MIN(id) FROM charge_station WHERE tenant_id=?", otherTenant);
        operator = number("SELECT id FROM sys_admin WHERE username='demo_admin_a'");
        otherOperator = number("SELECT id FROM sys_admin WHERE username='demo_admin_b'");
        db.update("INSERT INTO sys_admin(username,password_hash) VALUES('audit_station_admin','fixture'),('audit_platform','fixture')");
        manager = number("SELECT id FROM sys_admin WHERE username='audit_station_admin'");
        platform = number("SELECT id FROM sys_admin WHERE username='audit_platform'");
        db.update("INSERT INTO sys_admin_tenant(admin_id,tenant_id) VALUES(?,?)", manager, tenant);
        db.update("INSERT INTO sys_admin_role(admin_id,tenant_id,role_id) SELECT ?,?,id FROM sys_role WHERE role_code='STATION_MANAGER'", manager, tenant);
        db.update("INSERT INTO sys_admin_station(admin_id,tenant_id,station_id) VALUES(?,?,?)", manager, tenant, station);
        db.update("INSERT INTO sys_platform_admin(admin_id) VALUES(?)", platform);

        event(101, tenant, operator, station, null, "STATION_EDIT", "2024-02-28T23:59:59", "区间之前");
        event(102, tenant, operator, station, null, "STATION_PUBLICATION", FROM + "T00:00:00", "可公开");
        db.update("UPDATE sys_operation_log SET old_published=FALSE,new_published=TRUE WHERE id=102");
        event(103, tenant, manager, station, null, "FINANCE_REPORT_EXPORT", FROM + "T00:00:00", "每日");
        event(104, tenant, operator, station, manager, "STATION_ACCOUNT_CREATE", TO + "T23:59:59", "新增站长");
        event(105, tenant, platform, null, operator, "OPERATOR_ONBOARD", FROM + "T11:00:00", "平台内部备注");
        event(106, tenant, operator, otherStation, otherOperator, "STATION_EDIT", FROM + "T11:00:00", "异常外部对象");
        event(107, otherTenant, otherOperator, otherStation, null, "STATION_EDIT", FROM + "T11:00:00", "别的租户");
        event(108, tenant, operator, station, null, "STATION_EDIT", "2024-03-02T00:00:00", "超过结束日");
    }

    @Test
    void pagesStablyBetweenInclusiveBeijingDatesWithoutWritingLogs() throws Exception {
        long before = number("SELECT COUNT(*) FROM sys_operation_log");
        http.perform(query(tenant, operator).param("size", "2"))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.items[*].id").value(org.hamcrest.Matchers.contains("106", "105")))
                .andExpect(jsonPath("$.data.nextBeforeId").value("105"));
        http.perform(query(tenant, operator).param("beforeId", "105"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id").value(org.hamcrest.Matchers.contains("104", "103", "102")))
                .andExpect(jsonPath("$.data.items[0].createdAt").value(TO + "T23:59:59+08:00"))
                .andExpect(jsonPath("$.data.items[2].createdAt").value(FROM + "T00:00:00+08:00"))
                .andExpect(jsonPath("$.data.items[2].oldPublished").value(false))
                .andExpect(jsonPath("$.data.items[2].newPublished").value(true))
                .andExpect(jsonPath("$.data.nextBeforeId").value(nullValue()));
        assertEquals(before, number("SELECT COUNT(*) FROM sys_operation_log"));
    }

    @Test
    void filtersOnScopedActorsObjectsAndOperationCodes() throws Exception {
        http.perform(query(tenant, operator).param("actorId", Long.toString(operator)).param("stationId", Long.toString(station))
                .param("targetAdminId", Long.toString(manager)).param("operation", "STATION_ACCOUNT_CREATE"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value("104"))
                .andExpect(jsonPath("$.data.items[0].targetAdminUsername").value("audit_station_admin"))
                .andExpect(jsonPath("$.data.items[0].reason").value("新增站长"));
        http.perform(query(tenant, operator).param("actorId", Long.toString(manager)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("103"));
        http.perform(query(tenant, operator).param("operation", "OPERATOR_ONBOARD"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("105"))
                .andExpect(jsonPath("$.data.items[0].actorId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].actorUsername").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].reason").value(nullValue()));
        http.perform(query(tenant, operator).param("operation", "STATION_EDIT"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].id").value("106"))
                .andExpect(jsonPath("$.data.items[0].stationId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].targetAdminId").value(nullValue()))
                .andExpect(jsonPath("$.data.items[0].reason").value(nullValue()));
        for (String[] filter : new String[][] {{"actorId", Long.toString(platform)}, {"stationId", Long.toString(otherStation)},
                {"targetAdminId", Long.toString(otherOperator)}}) {
            http.perform(query(tenant, operator).param(filter[0], filter[1]))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.data.items.length()").value(0));
        }
    }

    @Test
    void rejectsUnauthorizedRolesAndInvalidFilters() throws Exception {
        http.perform(get(path(tenant)).param("from", FROM).param("to", TO)).andExpect(status().isUnauthorized());
        for (long actor : new long[] {otherOperator, platform, manager}) {
            http.perform(query(tenant, actor)).andExpect(status().isNotFound());
        }
        http.perform(query(otherTenant, operator)).andExpect(status().isNotFound());
        http.perform(query(tenant, operator, TO, FROM)).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator, FROM, "2024-03-31")).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator, "0999-12-31", "1000-01-01")).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator).param("size", "101")).andExpect(status().isBadRequest());
        http.perform(query(tenant, operator).param("operation", "unknown-value")).andExpect(status().isBadRequest());
    }

    private void event(long id, long tenantId, long actor, Long stationId, Long target, String operation, String time, String reason) {
        db.update("INSERT INTO sys_operation_log(id,tenant_id,admin_id,station_id,target_admin_id,operation,create_time,reason)"
                + " VALUES(?,?,?,?,?,?,?,?)", id, tenantId, actor, stationId, target, operation, LocalDateTime.parse(time), reason);
    }

    private MockHttpServletRequestBuilder query(long tenantId, long actor) { return query(tenantId, actor, FROM, TO); }
    private MockHttpServletRequestBuilder query(long tenantId, long actor, String from, String to) {
        return get(path(tenantId)).header("Authorization", "Bearer " + tokens.issue(actor)).param("from", from).param("to", to);
    }

    private static String path(long tenantId) { return "/api/v1/admin/operators/" + tenantId + "/operation-audit"; }
    private long number(String sql, Object... args) { return db.queryForObject(sql, Long.class, args); }
}
